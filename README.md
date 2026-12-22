# NokiGram

Telegram для старых кнопочных телефонов Nokia (J2ME, MIDP 2.0 / CLDC 1.1).
Проверено на Nokia E71 и N8.

Сам телефон не умеет современный Telegram и HTTPS, поэтому работа разделена на две части:

- **телефон** — маленькое J2ME-приложение (`src/`), которое показывает чаты и сообщения;
- **сервер** — прокси на Python (`proxy/`), который сидит на твоём компьютере, общается с Telegram через Telethon и отдаёт телефону простой текст и сжатые картинки.

```
Nokia  --HTTP-->  proxy (FastAPI + Telethon)  -->  Telegram
```

## Что умеет

- список чатов;
- чтение сообщений;
- фото в чатах (сервер сжимает их под ширину экрана);
- отправка сообщений, в том числе кириллицей;
- настройки сервера и ключа хранятся в памяти телефона.

В работе: звонки.

## Сервер

Нужен Python 3.10+ и свои `api_id` / `api_hash` с [my.telegram.org](https://my.telegram.org).

```bash
cd proxy
python -m venv venv
venv\Scripts\activate
pip install -r requirements.txt
copy .env.example .env      # и впиши свои значения
python login.py             # один раз: вход по QR-коду или по номеру
uvicorn server.main:app --host 0.0.0.0 --port 8000
```

`login.py` создаёт файл `nokia.session`. Это полный доступ к твоему аккаунту Telegram: никому его не передавай и не выкладывай.

`PROXY_KEY` — пароль между телефоном и сервером. Придумай длинный и случайный.

### Доступ не только из домашнего Wi-Fi

Можно поднять бесплатный туннель [cloudflared](https://developers.cloudflare.com/cloudflare-one/connections/connect-networks/downloads/):

```bash
cloudflared tunnel --url http://127.0.0.1:8000
```

Он выдаст адрес вида `https://drawn-rca-tennessee-charging.trycloudflare.com`. В телефоне можно ввести только слова: `drawn rca tennessee charging` — приложение само допишет домен и заменит HTTPS на HTTP.

## Телефон

Готовые `NokiGram.jar` и `NokiGram.jad` лежат в [Releases](../../releases).

При первом запуске откроются настройки:

- **Server** — адрес компьютера в локальной сети (например, `192.168.1.10:8000`) или слова туннеля;
- **Key** — твой `PROXY_KEY`.

### Сборка из исходников

Нужны [Sun Java Wireless Toolkit 2.5.2](https://www.oracle.com/java/technologies/java-archive-downloads-javame-downloads.html) и JDK 8.

```
build.bat
```

Если они установлены не в стандартные папки, укажи пути:

```
set WTK=D:\WTK2.5.2_01
set JDK8=D:\jdk8
build.bat
```

Результат появится в `build\`.

## API сервера

Все запросы требуют `?key=PROXY_KEY`. `fmt=txt` отдаёт строки, разделённые табуляцией, потому что в J2ME нет JSON-парсера.

| Метод | Путь | Что делает |
|---|---|---|
| GET | `/me` | текущий аккаунт |
| GET | `/chats` | список чатов |
| GET | `/messages?chat_id=` | сообщения чата |
| GET | `/photo?chat_id=&msg_id=&w=` | фото из сообщения, сжатое до ширины `w` |
| POST | `/send?chat_id=` | отправить текст (в теле запроса) |
| POST | `/send_photo?chat_id=` | отправить фото |
| POST | `/send_file?chat_id=&filename=` | отправить файл |
