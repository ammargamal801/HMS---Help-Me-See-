package org.hms.prototype;

import org.json.JSONException;
import org.json.JSONObject;

/** One reading from GET /status. Names and units follow the device API. */
final class DeviceStatus {
    final int frontMm;
    final int upMm;
    final int tiltDeg;

    private DeviceStatus(int frontMm, int upMm, int tiltDeg) {
        this.frontMm = frontMm;
        this.upMm = upMm;
        this.tiltDeg = tiltDeg;
    }

    static DeviceStatus parse(String text) throws JSONException {
        JSONObject json = new JSONObject(text);
        return new DeviceStatus(
                read(json, "front_mm", 0, Integer.MAX_VALUE),
                read(json, "up_mm", 0, Integer.MAX_VALUE),
                read(json, "tilt_deg", -180, 180));
    }

    private static int read(JSONObject json, String name, int min, int max) throws JSONException {
        Object value = json.get(name);
        if (!(value instanceof Number)) throw new JSONException(name + " is not a number");
        double number = ((Number) value).doubleValue();
        if (!(number >= min && number <= max)) throw new JSONException(name + " is out of range");
        return (int) Math.round(number);
    }
}
