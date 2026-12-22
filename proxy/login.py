# Run once: python login.py
# Logs in to Telegram and saves nokia.session next to this file.
import asyncio
import os

import qrcode
from telethon import functions
from telethon.errors import SessionPasswordNeededError, SendCodeUnavailableError

from server.main import client

WHERE = {
    "SentCodeTypeApp": "в приложение Telegram (чат 'Telegram' на другом устройстве)",
    "SentCodeTypeSms": "по SMS",
    "SentCodeTypeCall": "звонком (код продиктуют)",
    "SentCodeTypeFlashCall": "сбросом звонка (код = последние цифры номера)",
    "SentCodeTypeMissedCall": "пропущенным звонком (код = последние цифры номера)",
    "SentCodeTypeEmailCode": "на e-mail для входа",
    "SentCodeTypeSetUpEmailRequired": "Telegram требует сначала привязать e-mail (сделай вход в официальном приложении)",
    "SentCodeTypeFragmentSms": "через Fragment (анонимный номер)",
    "SentCodeTypeFirebaseSms": "по SMS (Firebase)",
}


def describe(sent):
    name = type(sent.type).__name__
    print("Код отправлен:", WHERE.get(name, name))
    if sent.next_type is not None:
        nxt = type(sent.next_type).__name__
        print("Если не придёт, введи r - следующий способ:", WHERE.get(nxt, nxt))


async def run():
    await client.connect()
    if await client.is_user_authorized():
        me = await client.get_me()
        print("Already logged in as:", me.first_name, "id", me.id)
        await client.disconnect()
        return

    mode = input("Login: 1 = QR code (recommended), 2 = phone + code: ").strip()
    if mode == "2":
        await login_code()
    else:
        await login_qr()

    me = await client.get_me()
    print("Logged in as:", me.first_name, me.last_name or "", "id", me.id)
    await client.disconnect()


async def login_qr():
    qr = await client.qr_login()
    while True:
        img_path = os.path.join(os.path.dirname(__file__), "login_qr.png")
        qrcode.make(qr.url).save(img_path)
        os.startfile(img_path)  # opens the picture
        print("Телефон: Telegram -> Настройки -> Устройства -> Подключить устройство")
        print("Отсканируй QR в открывшейся картинке (живёт ~30 сек)...")
        try:
            await qr.wait(timeout=30)
            break
        except asyncio.TimeoutError:
            print("QR устарел, делаю новый...")
            await qr.recreate()
        except SessionPasswordNeededError:
            password = input("Cloud password (2FA): ")
            await client.sign_in(password=password)
            break
    try:
        os.remove(img_path)
    except OSError:
        pass


async def login_code():
    phone = ""
    while not phone.startswith("+"):
        phone = input("Phone (+77...): ").strip().replace(" ", "")
    sent = await client.send_code_request(phone)
    describe(sent)

    while True:
        code = input("Code (or r to resend): ").strip()
        if code.lower() == "r":
            try:
                sent = await client(functions.auth.ResendCodeRequest(phone, sent.phone_code_hash))
                describe(sent)
            except SendCodeUnavailableError:
                print("Другого способа нет. Ищи код в чате 'Telegram' (поиск / архив).")
            continue
        break

    try:
        await client.sign_in(phone=phone, code=code, phone_code_hash=sent.phone_code_hash)
    except SessionPasswordNeededError:
        password = input("Cloud password (2FA): ")
        await client.sign_in(password=password)


client.loop.run_until_complete(run())
