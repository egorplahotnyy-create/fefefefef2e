package dev.visualclient;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayNetworkHandler;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.client.network.PlayerListEntry;
import net.minecraft.network.packet.c2s.play.PlayerActionC2SPacket;
import net.minecraft.network.packet.c2s.play.UpdateSelectedSlotC2SPacket;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityType;
import net.minecraft.entity.attribute.EntityAttributes;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.screen.slot.SlotActionType;
import net.minecraft.util.math.MathHelper;
import net.minecraft.world.Difficulty;

import java.util.List;

/**
 * AutoTotem. Кладёт тотем во вторую руку.
 * HP: когда здоровье (с поглощением) не выше порога.
 * Always: тотем в руке постоянно.
 * Smart: порог HP плюс предсказание урона: подсчёт урона от кристаллов и TNT по расстоянию и броне,
 * падение, огонь и игроки с оружием вплотную.
 * Ищет сначала в хотбаре, потом по всему инвентарю. В тот же тик, когда тотем сработал, берёт следующий.
 */
public final class Tallik {
    private static int cooldown;
    private static boolean hadTotem;
    private static int waitTicks;

    public static void tick(MinecraftClient mc) {
        if (cooldown > 0) cooldown--;
        if (waitTicks > 0) waitTicks--;
        if (!Module.TALLIK.enabled || mc.player == null || mc.world == null || mc.interactionManager == null) {
            hadTotem = false;
            waitTicks = 0;
            return;
        }
        ClientPlayerEntity p = mc.player;
        if (!p.isAlive() || p.isSpectator()) return;

        boolean has = p.getOffHandStack().isOf(Items.TOTEM_OF_UNDYING);
        // После пакетной подмены ждём ответ сервера, иначе пустая рука сойдёт за сработавший тотем.
        if (waitTicks > 0) {
            if (has) waitTicks = 0;
            else return;
        }
        boolean popped = hadTotem && !has;
        hadTotem = has;
        if (has) return;

        // Пока открыт сундук или другой контейнер, клики по инвентарю игрока сервер отклонит.
        if (p.currentScreenHandler != p.playerScreenHandler) return;
        // Тотем сработал: новый берём сразу, без ожидания.
        if (cooldown > 0 && !popped) return;
        if (!popped && !needTotem(mc, p)) return;

        int slot = findTotem(p);
        if (slot < 0) return;
        if (slot >= 36) {
            // Тотем в хотбаре: выбор слота, обмен с левой рукой и возврат слота в одном тике.
            // У игрока выбранный слот и предмет в руке не меняются: прежний предмет остаётся в руке.
            if (!swapFromHotbar(mc, p, slot - 36)) return;
            waitTicks = 3 + latencyTicks(mc, p);
        } else {
            mc.interactionManager.clickSlot(p.playerScreenHandler.syncId, slot, 40, SlotActionType.SWAP, p);
        }
        hadTotem = true;
        cooldown = 1;
    }

    private static boolean swapFromHotbar(MinecraftClient mc, ClientPlayerEntity p, int hotbarSlot) {
        ClientPlayNetworkHandler net = mc.getNetworkHandler();
        if (net == null) return false;
        int prev = p.getInventory().getSelectedSlot();
        if (hotbarSlot != prev) net.sendPacket(new UpdateSelectedSlotC2SPacket(hotbarSlot));
        net.sendPacket(new PlayerActionC2SPacket(PlayerActionC2SPacket.Action.SWAP_ITEM_WITH_OFFHAND,
                BlockPos.ORIGIN, Direction.DOWN));
        if (hotbarSlot != prev) net.sendPacket(new UpdateSelectedSlotC2SPacket(prev));
        return true;
    }

    private static int latencyTicks(MinecraftClient mc, ClientPlayerEntity p) {
        ClientPlayNetworkHandler net = mc.getNetworkHandler();
        if (net == null) return 0;
        PlayerListEntry e = net.getPlayerListEntry(p.getUuid());
        return e == null ? 0 : Math.min(10, e.getLatency() / 50);
    }

    private static boolean needTotem(MinecraftClient mc, ClientPlayerEntity p) {
        float hp = p.getHealth() + p.getAbsorptionAmount();
        return switch (Config.tallikMode) {
            case 1 -> true;
            case 2 -> hp <= Config.tallikHealth || predictedDamage(mc, p) >= hp - 0.5f;
            default -> hp <= Config.tallikHealth;
        };
    }

    /** Оценка входящего урона за ближайшие тики. */
    private static float predictedDamage(MinecraftClient mc, ClientPlayerEntity p) {
        float dmg = 0f;
        float hp = p.getHealth() + p.getAbsorptionAmount();

        if (!p.isOnGround() && !p.isTouchingWater() && !p.isClimbing() && p.fallDistance > 3.0) {
            dmg = Math.max(dmg, (float) (p.fallDistance - 3.0));
        }
        if (p.isOnFire() && hp <= 10f) dmg = Math.max(dmg, hp);

        // Кристаллы (мощность 6) и TNT (мощность 4): урон считается по расстоянию и броне.
        List<Entity> boom = mc.world.getOtherEntities(p, p.getBoundingBox().expand(12.0),
                e -> e.getType() == EntityType.END_CRYSTAL || e.getType() == EntityType.TNT);
        float sum = 0f;
        for (Entity e : boom) {
            float power = e.getType() == EntityType.END_CRYSTAL ? 6f : 4f;
            sum += explosionDamage(mc, p, e, power);
        }
        dmg = Math.max(dmg, sum);

        // Игрок с оружием вплотную: удар топором или булавой может снести много здоровья.
        for (PlayerEntity other : mc.world.getPlayers()) {
            if (other == p || !other.isAlive() || other.isSpectator()) continue;
            if (Config.isWhitelisted(other.getName().getString())) continue;
            if (p.squaredDistanceTo(other) > 5.0 * 5.0) continue;
            ItemStack held = other.getMainHandStack();
            if (held.isOf(Items.MACE)) dmg = Math.max(dmg, 12f);
            else if (held.isIn(net.minecraft.registry.tag.ItemTags.AXES)) dmg = Math.max(dmg, 10f);
            else if (held.isIn(net.minecraft.registry.tag.ItemTags.SWORDS)) dmg = Math.max(dmg, 8f);
        }
        return dmg;
    }

    /** Приближённый урон взрыва: расстояние, видимость, сложность, броня и прочность брони. */
    private static float explosionDamage(MinecraftClient mc, ClientPlayerEntity p, Entity source, float power) {
        double radius = power * 2.0;
        double dist = Math.sqrt(p.squaredDistanceTo(source.getX(), source.getY(), source.getZ()));
        if (dist >= radius) return 0f;
        double exposure = p.canSee(source) ? 1.0 : 0.35;
        double impact = (1.0 - dist / radius) * exposure;
        float dmg = (float) ((impact * impact + impact) / 2.0 * 7.0 * radius + 1.0);

        Difficulty diff = mc.world.getDifficulty();
        if (diff == Difficulty.PEACEFUL) return 0f;
        if (diff == Difficulty.EASY) dmg = Math.min(dmg / 2f + 1f, dmg);
        else if (diff == Difficulty.HARD) dmg *= 1.5f;

        float armor = (float) p.getArmor();
        float toughness = (float) p.getAttributeValue(EntityAttributes.ARMOR_TOUGHNESS);
        float red = MathHelper.clamp(armor - dmg / (2f + toughness / 4f), armor * 0.2f, 20f);
        dmg *= 1f - red / 25f;
        if (armor > 0f) dmg *= 0.75f; // грубая поправка на защиту зачарованием
        return dmg;
    }

    /** Номер слота в playerScreenHandler: хотбар 36-44, остальной инвентарь 9-35. */
    private static int findTotem(ClientPlayerEntity p) {
        for (int i = 0; i < 9; i++) {
            if (p.getInventory().getStack(i).isOf(Items.TOTEM_OF_UNDYING)) return 36 + i;
        }
        for (int i = 9; i < 36; i++) {
            if (p.getInventory().getStack(i).isOf(Items.TOTEM_OF_UNDYING)) return i;
        }
        return -1;
    }
}
