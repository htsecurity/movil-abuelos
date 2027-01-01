package org.abueloos.familia;

public final class ChurchSettingSelfTest {
    private static void must(boolean ok) { if (!ok) throw new AssertionError(); }
    public static void main(String[] args) {
        must("button:churches".equals(ChurchSetting.ITEM));
        must("sound:churches".equals(ChurchSetting.TARGET));
        must("refresh_apps".equals(ChurchSetting.KIND));
        must(ChurchSetting.read("on") == ChurchSetting.ON);
        must(ChurchSetting.read("off") == ChurchSetting.OFF);
        must(ChurchSetting.read("paused") == ChurchSetting.PAUSED);
        for (String k : new String[]{null, "", "inside", "true", "obsolete", "ON"}) {
            must(ChurchSetting.read(k) == null);
        }
        must(ChurchSetting.OFF.nextArgs().equals("{\"enabled\":true}"));
        must(ChurchSetting.ON.nextArgs().equals("{\"enabled\":false}"));
        must(ChurchSetting.PAUSED.nextArgs().equals(ChurchSetting.ON.nextArgs()));
        must(ChurchSetting.pending("pending", 1_000L, 3_000L));
        must(ChurchSetting.pending("running", 1_000L, 3_000L));
        must(!ChurchSetting.pending("running", 1_000L, 200_000_000L));
        must(!ChurchSetting.pending("pending", 0L, 1_000L));
        for (String state : new String[]{"done","rejected","cancelled","failed",""}) {
            must(!ChurchSetting.pending(state, 1_000L, 3_000L));
        }
        System.out.println("OK — opción de iglesias en Familia");
    }
}
