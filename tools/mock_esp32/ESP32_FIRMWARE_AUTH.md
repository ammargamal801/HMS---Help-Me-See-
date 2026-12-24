# ESP32-CAM firmware: require X-HMS-Key (NOT in this repository)

No firmware source exists in this repository, so this change must be made in the firmware project.
It has not been compiled or run on a board. It assumes the ESP-IDF / Arduino-ESP32
`esp_http_server`, which the standard CameraWebServer example uses. Endpoints, JSON fields and
units do not change.

1. Create `secrets.h` next to the firmware and add it to that project's `.gitignore`:

```c
#pragma once
#define HMS_DEVICE_KEY "the same value as hms.device.key in local.properties"
```

2. Add this to the file that registers the handlers:

```c
#include <string.h>
#include "esp_http_server.h"
#include "secrets.h"

// True only if the X-HMS-Key header is present and equals HMS_DEVICE_KEY.
static bool hms_key_ok(httpd_req_t *req) {
    const size_t key_len = strlen(HMS_DEVICE_KEY);
    size_t len = httpd_req_get_hdr_value_len(req, "X-HMS-Key");
    char buf[128];
    if (len == 0 || len != key_len || len >= sizeof(buf)) return false;
    if (httpd_req_get_hdr_value_str(req, "X-HMS-Key", buf, sizeof(buf)) != ESP_OK) return false;
    unsigned char diff = 0;                      // constant-time compare
    for (size_t i = 0; i < key_len; i++) diff |= (unsigned char)(buf[i] ^ HMS_DEVICE_KEY[i]);
    return diff == 0;
}

static esp_err_t hms_reject(httpd_req_t *req) {
    httpd_resp_set_status(req, "401 Unauthorized");
    httpd_resp_set_type(req, "text/plain");
    return httpd_resp_send(req, "Missing or invalid X-HMS-Key", HTTPD_RESP_USE_STRLEN);
}
```

3. Make this the FIRST statement of both handlers, before `esp_camera_fb_get()` or any sensor read:

```c
if (!hms_key_ok(req)) return hms_reject(req);
```

4. Behaviour to expect: a missing or wrong key gets HTTP 401 on `/capture` and `/status`. The Android
   app treats 401/403 as a rejected key: it stops polling at once and returns to the phone camera,
   without announcing a disconnection.

Limits: the header is sent over plain HTTP, so anyone on the same Wi-Fi network can read and replay
it. It stops casual access, not a determined attacker, and the key is also inside the APK. The
buzzer logic is untouched. Re-test on the real board before relying on it.
