package org.hms.prototype;

/** Running minimum, average and maximum. Used on the UI thread only. */
final class LatencyStats {
    private long count;
    private long total;
    private long min = Long.MAX_VALUE;
    private long max;

    String add(long ms) {
        count++;
        total += ms;
        min = Math.min(min, ms);
        max = Math.max(max, ms);
        return "samples=" + count + " avg=" + total / count + "ms min=" + min + "ms max=" + max + "ms";
    }
}
