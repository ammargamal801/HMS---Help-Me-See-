# Mock ESP32-CAM (Windows)

Needs Python 3.7 or newer. No packages to install.

1. Keep `test.jpg` (320x240, a chair) beside `mock_esp32.py`.
2. Open PowerShell in this folder.
3. Run `python mock_esp32.py`. If Windows Firewall asks, allow it on **Private** networks.
4. In a second PowerShell window run `ipconfig`.
5. Note the **IPv4 Address** under the Wi-Fi adapter.
6. Connect the phone to the same Wi-Fi network as the laptop.
7. The browser cannot send the key header, so skip the browser check and use the app (see below).
8. In the app: Around me > Device address > enter `LAPTOP_IP:8080` > Save.
    The port is required for the mock; an address without one uses port 80 (the real device).
9. Choose "Use device camera", then "Start describing".

Turn off any VPN on the phone and laptop. A VPN can block access to the local network.

## Disconnection test
Press Ctrl+C while the app is describing. After about 5 to 10 seconds the app should announce
the disconnection once and continue with the phone camera. Start the server again and choose
"Use device camera" to reconnect.

## Latency
In Android Studio, filter Logcat by `HMS latency`. Each announcement logs one sample. Press Stop
and Start to get the next one, and ignore the first run after opening the screen.

## If the phone browser cannot connect
Check that the Wi-Fi network is set to Private in Windows, that the firewall allows Python, and
that the router does not isolate wireless clients. A phone hotspot is a quick way to check.

## Device key `X-HMS-Key` (active)
The app sends `X-HMS-Key` on every `/capture` and `/status` request, and the mock rejects a missing
or wrong key with HTTP 401. The server will not start without a key.

1. Make a key (any printable text without spaces; 32 hex characters is fine) and keep it private:
   `python -c "import secrets; print(secrets.token_hex(16))"`
2. Add one line to `local.properties` in the project root (git-ignored, never commit it):
   `hms.device.key=PASTE_YOUR_KEY_HERE`
3. Rebuild the app in Android Studio. The same file is what `mock_esp32.py` reads, so the app and the
   mock always agree. Use only letters, digits, `-` and `_` so no escaping is needed.
4. Run the mock from this folder: `python mock_esp32.py`
   (or `$env:HMS_KEY="PASTE_YOUR_KEY_HERE"; python mock_esp32.py`).
5. Tests: `python test_mock_auth.py`.

The key is compiled into the APK through BuildConfig, so this keeps it out of Git but is not secure
storage, and the header travels over plain HTTP on the local network.

Browser checks now need the header, so open `/capture` from the app, or test from a laptop:
`curl.exe -H "X-HMS-Key: PASTE_YOUR_KEY_HERE" http://LAPTOP_IP:8080/status`

If the app says the key is missing, `hms.device.key` was empty at build time. If it says the device
rejected the key, the app and the mock (or firmware) have different keys.
Firmware side: see `ESP32_FIRMWARE_AUTH.md`.

## HTTP policy
The app's network security config denies cleartext HTTP for every normal HTTP stack. The device
client uses its own socket and only accepts local IPv4 addresses, because Android cannot allow
"the device" by IP range. Do not add other `http://` calls to the app.
