package dev.visualclient;

import net.minecraft.client.network.PlayerListEntry;

/** Помощники для списка игроков (таб). */
public final class Tab {
    /** Ник игрока из записи таба. Метод профиля вызывается через рефлексию: его название зависит от версии authlib. */
    public static String nick(PlayerListEntry entry) {
        Object profile = entry.getProfile();
        if (profile == null) return "";
        for (String method : new String[]{"name", "getName"}) {
            try {
                Object r = profile.getClass().getMethod(method).invoke(profile);
                if (r instanceof String s) return s;
            } catch (ReflectiveOperationException | RuntimeException ignored) {
            }
        }
        return "";
    }
}
