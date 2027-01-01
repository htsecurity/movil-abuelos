package org.abueloos.os;

public final class ChurchSwitchSelfTest {
    private static void must(boolean value) { if (!value) throw new AssertionError(); }
    public static void main(String[] args) {
        for (boolean want : new boolean[]{true, false}) {
            String argsText = "{\"enabled\":" + want + "}";
            must(Boolean.valueOf(want).equals(ChurchSwitch.parse("sound:churches", "", argsText)));
            must(ChurchSwitch.parse("access:level","", argsText) == null);
            must(ChurchSwitch.parse("sound:churches", "otra cosa", argsText) == null);
        }
        for (String invalid : new String[]{null, "", "{}", "true", "{\"enabled\":1}", "{\"enabled\":\"true\"}",
                "{\"enabled\":true,\"gps\":true}", "{\"enabled\":false,\"enabled\":true}"}) {
            must(ChurchSwitch.parse("sound:churches", "", invalid) == null);
        }
        must(ChurchSwitch.state(false, false).equals("off"));
        must(ChurchSwitch.state(false, true).equals("off"));
        must(ChurchSwitch.state(true, false).equals("paused"));
        must(ChurchSwitch.state(true, true).equals("on"));
        System.out.println("OK — opción de iglesias, modo pausado y órdenes inválidas");
    }
}
