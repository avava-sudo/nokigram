import io
import os
import logging
from contextlib import asynccontextmanager
from fastapi.responses import PlainTextResponse, Response
from fastapi import FastAPI, HTTPException, Request
from PIL import Image
from telethon import TelegramClient, functions, types
from telethon.utils import get_display_name
try:
    from bridge import open_chat, start_call_in_telegram
except ImportError:
    open_chat = None
    start_call_in_telegram = None


logger = logging.getLogger("nokigram")
AUDIO_DIR = os.path.join(os.path.dirname(os.path.dirname(__file__)), "audio")
os.makedirs(AUDIO_DIR, exist_ok=True)


def load_dotenv():
    env_path = os.path.join(os.path.dirname(os.path.dirname(__file__)), ".env")
    if not os.path.isfile(env_path):
        return
    with open(env_path, encoding="utf-8") as env_file:
        for line in env_file:
            line = line.strip()
            if not line or line.startswith("#") or "=" not in line:
                continue
            name, value = line.split("=", 1)
            os.environ.setdefault(name.strip(), value.strip().strip("\"'"))


load_dotenv()
TG_API_ID = int(os.getenv("TG_API_ID", "0"))
TG_API_HASH = os.getenv("TG_API_HASH", "")
PROXY_KEY = os.getenv("PROXY_KEY")

# nokia.session = full access to the account, it is in .gitignore
SESSION_PATH = os.path.join(os.path.dirname(os.path.dirname(__file__)), "nokia")
client = TelegramClient(SESSION_PATH, TG_API_ID, TG_API_HASH)


@asynccontextmanager
async def lifespan(app):
    await client.connect()
    if not await client.is_user_authorized():
        print("!!! Telegram: not logged in. Run: python login.py")
    yield
    await client.disconnect()


app = FastAPI(lifespan=lifespan)


def check_key(key: str):
    if key != PROXY_KEY:
        raise HTTPException(status_code=403, detail="Invalid proxy key")


async def check_login():
    if not await client.is_user_authorized():
        raise HTTPException(status_code=500, detail="Telegram not logged in, run login.py")


def clean(value):
    # one field = one line for the phone: no tabs / line breaks inside
    text = str(value).replace("\t", " ").replace("\n", " ").replace("\r", " ")
    # emoji are 4 bytes in UTF-8, old phones (CLDC) crash on them -> "?"
    return "".join(ch if ord(ch) <= 0xFFFF else "?" for ch in text)


def random_call_id():
    return int.from_bytes(os.urandom(4), "big", signed=True)


def call_protocol():
    return types.PhoneCallProtocol(
        udp_p2p=True,
        udp_reflector=True,
        min_layer=65,
        max_layer=65,
        library_versions=["65"],
    )


def to_lines(items, keys):
    # [{"id": 1, "name": "A"}, ...] -> "1<TAB>A<NEWLINE>..."  (J2ME has no JSON parser)
    return "\n".join(
        "\t".join(clean(item.get(key, "")) for key in keys)
        for item in items
    )


@app.get("/me")
async def get_me(key: str):
    check_key(key)
    await check_login()

    me = await client.get_me()
    name = (me.first_name or "") + " " + (me.last_name or "")
    return {
        "id": me.id,
        "name": name.strip(),
        "username": me.username or "",
    }


@app.get("/chats")
async def get_chats(key: str, limit: int = 20, fmt: str = "json"):
    check_key(key)
    await check_login()

    chats = []
    async for dialog in client.iter_dialogs(limit=limit):
        if dialog.is_user:
            chat_type = "user"
        elif dialog.is_group:
            chat_type = "group"
        else:
            chat_type = "channel"

        last = ""
        if dialog.message and dialog.message.message:
            last = dialog.message.message[:50]

        chats.append({
            "id": dialog.id,
            "name": dialog.name or "",
            "username": getattr(dialog.entity, "username", None) or "",
            "type": chat_type,
            "unread": dialog.unread_count,
            "last": last,
        })

    if fmt == "json":
        return {"items": chats}
    return PlainTextResponse(to_lines(chats, ["id", "name", "unread", "last"]))


@app.get("/messages")
async def get_messages(key: str, chat_id: int, offset_id: int = 0, limit: int = 20, fmt: str = "json"):
    check_key(key)
    await check_login()
    messages_chats = []
    async for message in client.iter_messages(chat_id, offset_id=offset_id, limit=limit):
        if message.message:
            text = message.message
        elif message.photo:
            text = "[фото]"
        elif message.sticker:
            text = "[стикер]"
        elif message.voice:
            text = "[голосовое]"
        elif message.video:
            text = "[видео]"
        elif message.document:
            text = "[файл]"
        else:
            text = ""

        messages_chats.append({
            "id": message.id,
            "out": message.out,
            "from": get_display_name(message.sender) if message.sender else "",
            "text": text,
            "date": message.date.astimezone().strftime("%d.%m %H:%M"),
            # message id if there is a photo, the phone asks /photo with it
            "photo": message.id if message.photo else "",
        })

    if fmt == "json":
        return {"items": messages_chats}
    return PlainTextResponse(to_lines(messages_chats, ["from", "date", "text", "photo"]))


@app.get("/photo")
async def get_photo(key: str, chat_id: int, msg_id: int, w: int = 200):
    check_key(key)
    await check_login()

    message = await client.get_messages(chat_id, ids=msg_id)
    if not message or not message.photo:
        raise HTTPException(status_code=404, detail="No photo in this message")

    # 1. download the photo from Telegram into memory
    data = await client.download_media(message, file=bytes)

    # 2. shrink it to the phone screen width
    img = Image.open(io.BytesIO(data)).convert("RGB")
    w = max(16, min(w, 640))
    if img.width > w:
        h = img.height * w // img.width
        img = img.resize((w, h))

    # 3. PNG with 256 colors: every J2ME phone can show PNG, and the file stays small
    img = img.quantize(colors=256)
    out = io.BytesIO()
    img.save(out, format="PNG", optimize=True)
    return Response(content=out.getvalue(), media_type="image/png")


@app.post("/send")
async def send_message(key: str, chat_id: int, request: Request, text: str = ""):
    check_key(key)
    await check_login()

    # 1. text from URL (/docs), otherwise from POST body (phone)
    if not text:
        text = (await request.body()).decode("utf-8").strip()

    # 2. nothing to send
    if not text:
        raise HTTPException(status_code=400, detail="Message text is empty")

    # 3. send once
    m = await client.send_message(chat_id, text)

    # 4. answer to the phone
    return {"id": m.id, "date": m.date.astimezone().strftime("%d.%m %H:%M")}


@app.post("/send_photo")
async def send_photo(key: str, chat_id: int, request: Request):
    check_key(key)
    await check_login()

    data = await request.body()

    if not data:
        raise HTTPException(status_code=400, detail="Photo is empty")

    m = await client.send_file(chat_id, io.BytesIO(data))

    return {"id": m.id, "date": m.date.astimezone().strftime("%d.%m %H:%M")}


@app.post("/send_file")
async def send_file(key: str, chat_id: int, request: Request, filename: str = "file"):
    check_key(key)
    await check_login()

    data = await request.body()
    if not data:
        raise HTTPException(status_code=400, detail="File is empty")

    # Keep only a file name: old phones may send a full path or Windows/Unix separators.
    filename = filename.replace("\\", "/").rsplit("/", 1)[-1].strip()
    filename = "".join(ch for ch in filename if ord(ch) >= 32 and ch not in "\t\r\n")
    if not filename:
        filename = "file"

    file = io.BytesIO(data)
    file.name = filename
    m = await client.send_file(chat_id, file, force_document=True)

    return {"id": m.id, "date": m.date.astimezone().strftime("%d.%m %H:%M")}


@app.post("/audio")
async def receive_audio(key: str, chat_id: int, request: Request):
    check_key(key)
    await check_login()

    data = await request.body()
    if not data:
        raise HTTPException(status_code=400, detail="Audio is empty")

    audio_path = os.path.join(AUDIO_DIR, f"{chat_id}.raw")
    with open(audio_path, "wb") as audio_file:
        audio_file.write(data)

    return {"bytes": len(data), "chat_id": chat_id}


@app.get("/call")
async def call(key: str, chat_id: int):
    check_key(key)
    await check_login()
    if open_chat is None:
        raise HTTPException(status_code=501, detail="Calls are not available yet")

    try:
        opened = await open_chat(client, chat_id)
        if not opened:
            raise HTTPException(status_code=404, detail="Telegram Call button not found")
        call_started = start_call_in_telegram()
        if not call_started:
            return Response(
                content='{"status":"chat opened","call_started":false}',
                status_code=202,
                media_type="application/json",
            )
    except HTTPException:
        raise
    except Exception as e:
        logger.exception("Failed to open Telegram chat for chat_id=%s", chat_id)
        raise HTTPException(
            status_code=500,
            detail=f"{type(e).__name__}: {str(e)}",
        )

    return {"status": "chat opened"}

@app.get("/status")
async def status(key: str):
    check_key(key)
    await check_login()

    # 1. get the current status of the Telegram client
    is_connected = client.is_connected()
    is_authorized = await client.is_user_authorized()

    return {
        "connected": is_connected,
        "authorized": is_authorized
    }
@app.post("/start")
async def start(key: str):
    check_key(key)
    await check_login()

    # 1. start the Telegram client if not already started
    if not client.is_connected():
        await client.connect()

    return {"status": "client started"}
@app.post("/call_wait")
async def call_wait(key: str, chat_id: int):
    check_key(key)
    await check_login()

    try:
        user = await client.get_input_entity(chat_id)
        await client(functions.phone.RequestCallRequest(
            user_id=user,
            random_id=random_call_id(),
            g_a_hash=b"",
            protocol=call_protocol(),
        ))
    except Exception as e:
        logger.exception("Failed to initiate call_wait for chat_id=%s", chat_id)
        raise HTTPException(
            status_code=500,
            detail=f"{type(e).__name__}: {str(e)}",
        )

    return {"status": "call requested"}
@app.get("/ping")
async def ping(key: str):
    check_key(key)
    await check_login()

    return {"status": "ping"}