# Mock ESP32-CAM (Windows)

Needs Python 3.7 or newer. No packages to install.

1. Keep `test.jpg` (320x240, a chair) beside `mock_esp32.py`.
2. Open PowerShell in this folder.
3. Run `python mock_esp32.py`. If Windows Firewall asks, allow it on **Private** networks.
4. In a second PowerShell window run `ipconfig`.
5. Note the **IPv4 Address** under the Wi-Fi adapter.
6. Connect the phone to the same Wi-Fi network as the laptop.
7. On the phone browser open `http://LAPTOP_IP:8080/capture` (you should see the chair).
8. Open `http://LAPTOP_IP:8080/status` (you should see the three readings).
9. In the app: Around me > Device address > enter `LAPTOP_IP:8080` > Save.
    The port is required for the mock; an address without one uses port 80 (the real device).
10. Choose "Use device camera", then "Start describing".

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
