package dev.visualclient;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayNetworkHandler;
import net.minecraft.client.network.PlayerListEntry;
import net.minecraft.text.Text;
import net.minecraft.world.GameMode;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * Staff list: администрация в сети. Игрок считается стаффом, если в табе у него есть приставка
 * с рангом (admin, mod, helper, админ, модер...) или его ник добавлен командой .staff add.
 * Спектатор отмечается как SPEC: так обычно выглядит стафф, который наблюдает за игроками.
 */
public final class StaffList {
    public record Row(Text label, boolean spectator) { }

    private static final Pattern RANK = Pattern.compile(
            "\\b(admin|adm|owner|moder|moderator|mod|helper|staff|dev|developer|creator|founder|manager|support|curator"
                    + "|админ\\p{L}*|модер\\p{L}*|хелпер\\p{L}*|владелец|создатель|куратор|поддержка|стафф|разраб\\p{L}*)\\b",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE | Pattern.UNICODE_CHARACTER_CLASS);

    private static List<Row> cache = new ArrayList<>();
    private static long cachedAt;

    public static List<Row> rows(MinecraftClient mc) {
        long now = System.currentTimeMillis();
        if (now - cachedAt < 500) return cache;
        cachedAt = now;
        List<Row> rows = new ArrayList<>();
        ClientPlayNetworkHandler net = mc.getNetworkHandler();
        if (net != null) {
            for (PlayerListEntry e : net.getPlayerList()) {
                String nick = Tab.nick(e);
                Text label = mc.inGameHud.getPlayerListHud().getPlayerName(e);
                String plain = label.getString();
                // Ник убираем из строки, чтобы ник вроде ModernGamer не считался рангом.
                String prefixes = nick.isEmpty() ? plain : plain.replace(nick, " ");
                if (!Config.isStaff(nick) && !RANK.matcher(prefixes).find()) continue;
                rows.add(new Row(label, e.getGameMode() == GameMode.SPECTATOR));
            }
        }
        cache = rows;
        return rows;
    }
}
