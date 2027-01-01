package org.abueloos.os;

/** Only an absolute on/off request. No location, zone or permissions in this order. */
final class ChurchSwitch {
    static final String TARGET = "sound:churches";
    static final String ITEM = "button:churches";
    private ChurchSwitch() {}
    static Boolean parse(String target, String label, String args) {
        if (!TARGET.equals(target) || !"".equals(label)) return null;
        if ("{\"enabled\":true}".equals(args)) return Boolean.TRUE;
        if ("{\"enabled\":false}".equals(args)) return Boolean.FALSE;
        return null;
    }
    static String state(boolean enabled, boolean precise) {
        return !enabled ? "off" : precise ? "on" : "paused";
    }
}
