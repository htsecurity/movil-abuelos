package org.abueloos.familia;

/** Last setting reported by the phone. No visit or religious activity is exposed. */
enum ChurchSetting {
    OFF("Desactivado"), ON("Activado"),
    PAUSED("En pausa. En su móvil tiene que autorizar la ubicación precisa para Familia.");

    static final String KIND = "refresh_apps", TARGET = "sound:churches", ITEM = "button:churches";
    final String status;
    ChurchSetting(String status) { this.status = status; }

    static ChurchSetting read(String value) {
        if ("off".equals(value)) return OFF;
        if ("on".equals(value)) return ON;
        if ("paused".equals(value)) return PAUSED;
        return null;
    }
    boolean enabled() { return this != OFF; }
    String nextArgs() { return enabled() ? "{\"enabled\":false}" : "{\"enabled\":true}"; }
    String action() { return enabled() ? "Desactivar" : "Activar"; }
    static boolean pending(String status, long issued, long now) {
        return ("pending".equals(status) || "running".equals(status))
                && issued > 0 && issued >= now - 48L * 3600000 && issued <= now + 600000;
    }
}
