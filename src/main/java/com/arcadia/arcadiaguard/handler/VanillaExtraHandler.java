package com.arcadia.arcadiaguard.handler;

import com.arcadia.arcadiaguard.api.flag.BooleanFlag;
import com.arcadia.arcadiaguard.flag.BuiltinFlags;
import com.arcadia.arcadiaguard.guard.GuardService;
import com.arcadia.arcadiaguard.zone.ProtectedZone;
import java.util.Optional;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.BucketItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.neoforged.neoforge.event.CommandEvent;
import net.neoforged.neoforge.event.ServerChatEvent;
import net.neoforged.neoforge.event.entity.EntityTravelToDimensionEvent;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.neoforged.neoforge.event.level.BlockEvent;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;

/**
 * Handlers pour les flags vanilla additionnels (parite YAWP) :
 * use-elytra, use-portal, till-farmland, strip-wood, shovel-path,
 * scoop-fluids, place-fluids, send-chat, exec-command.
 */
public final class VanillaExtraHandler {

    private final GuardService guard;

    public VanillaExtraHandler(GuardService guard) {
        this.guard = guard;
    }

    /** Bloque l'elytra dans les zones avec USE_ELYTRA=deny. Tick toutes les 10 ticks via PlayerEventHandler. */
    public void onPlayerTick(PlayerTickEvent.Post event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) return;
        if (!player.isFallFlying()) return;
        if (player.tickCount % 10 != 0) return;
        Level level = player.level();
        if (level.isClientSide()) return;
        if (guard.shouldBypass(player)) return;
        BlockPos pos = player.blockPosition();
        ProtectedZone zone = zoneAt(level, pos);
        if (zone != null && guard.isZoneMember(player, zone)) return;
        if (!guard.isZoneDenying(level, pos, BuiltinFlags.USE_ELYTRA)) return;
        player.stopFallFlying();
        String zoneName = zone != null ? zone.name() : "(dimension)";
        sendDeny(player, "use_elytra", zoneName);
        guard.auditDenied(player, zoneName, pos, BuiltinFlags.USE_ELYTRA, "use_elytra");
    }

    /** Empeche le changement de dimension via portail si USE_PORTAL=deny. */
    public void onTravelDim(EntityTravelToDimensionEvent event) {
        Entity entity = event.getEntity();
        if (!(entity instanceof ServerPlayer player)) return;
        Level level = player.level();
        if (level.isClientSide()) return;
        if (guard.shouldBypass(player)) return;
        BlockPos pos = player.blockPosition();
        ProtectedZone zone = zoneAt(level, pos);
        if (zone != null && guard.isZoneMember(player, zone)) return;
        if (!guard.isZoneDenying(level, pos, BuiltinFlags.USE_PORTAL)) return;
        event.setCanceled(true);
        String zoneName = zone != null ? zone.name() : "(dimension)";
        sendDeny(player, "use_portal", zoneName);
        guard.auditDenied(player, zoneName, pos, BuiltinFlags.USE_PORTAL, "use_portal");
    }

    /** Couvre till-farmland (houe), strip-wood (hache), shovel-path (pelle). */
    public void onBlockToolModification(BlockEvent.BlockToolModificationEvent event) {
        if (!(event.getPlayer() instanceof ServerPlayer player)) return;
        Level level = player.level();
        if (level.isClientSide()) return;
        if (guard.shouldBypass(player)) return;
        BlockPos pos = event.getPos();
        ProtectedZone zone = zoneAt(level, pos);
        if (zone != null && guard.isZoneMember(player, zone)) return;

        BooleanFlag flag = switch (event.getItemAbility().name()) {
            case "till" -> BuiltinFlags.TILL_FARMLAND;
            case "strip" -> BuiltinFlags.STRIP_WOOD;
            case "shovel_flatten" -> BuiltinFlags.SHOVEL_PATH;
            default -> null;
        };
        if (flag == null) return;
        if (!guard.isZoneDenying(level, pos, flag)) return;
        event.setCanceled(true);
        String action = flag.id().replace('-', '_');
        sendDeny(player, action);
        String zoneName = zone != null ? zone.name() : "(dimension)";
        guard.auditDenied(player, zoneName, pos, flag, action);
    }

    /** Helper : resout la zone a une position (null si hors zone). */
    private ProtectedZone zoneAt(Level level, BlockPos pos) {
        return guard.zoneManager().findZoneContaining(level, pos)
            .map(z -> (ProtectedZone) z).orElse(null);
    }

    /** SCOOP_FLUIDS (seau vide -> rempli) + PLACE_FLUIDS (seau rempli -> pose).
     * Handle via RightClickBlock (raytrace fluide touche le bloc cible) ET RightClickItem
     * (clic dans le vide, seau fait son propre raytrace). Covers both paths cote NeoForge 1.21.1. */
    public void onBucketUse(PlayerInteractEvent.RightClickBlock event) {
        handleBucket(event.getEntity(), event.getItemStack(), event.getPos(), event);
    }

    public void onBucketUseItem(PlayerInteractEvent.RightClickItem event) {
        handleBucket(event.getEntity(), event.getItemStack(), event.getEntity().blockPosition(), event);
    }

    private void handleBucket(net.minecraft.world.entity.player.Player p, ItemStack stack, BlockPos pos,
                              net.neoforged.neoforge.event.entity.player.PlayerInteractEvent event) {
        if (!(p instanceof ServerPlayer player)) return;
        Level level = player.level();
        if (level.isClientSide()) return;
        if (!(stack.getItem() instanceof BucketItem)) return;
        if (guard.shouldBypass(player)) return;
        ProtectedZone zone = zoneAt(level, pos);
        if (zone != null && guard.isZoneMember(player, zone)) return;

        boolean empty = stack.is(Items.BUCKET);
        BooleanFlag flag = empty ? BuiltinFlags.SCOOP_FLUIDS : BuiltinFlags.PLACE_FLUIDS;
        if (!guard.isZoneDenying(level, pos, flag)) return;
        // Cancel + FAIL result pour empecher BucketItem.use() de s'executer dans tous les cas.
        if (event instanceof PlayerInteractEvent.RightClickBlock rcb) {
            rcb.setCanceled(true);
            rcb.setCancellationResult(net.minecraft.world.InteractionResult.FAIL);
        } else if (event instanceof PlayerInteractEvent.RightClickItem rci) {
            rci.setCanceled(true);
            rci.setCancellationResult(net.minecraft.world.InteractionResult.FAIL);
        }
        String action = empty ? "scoop_fluids" : "place_fluids";
        sendDeny(player, action);
        String zoneName = zone != null ? zone.name() : "(dimension)";
        guard.auditDenied(player, zoneName, pos, flag, action);
    }

    /** Bloque l'envoi de messages chat si SEND_CHAT=deny (zone ou dimension). */
    public void onChat(ServerChatEvent event) {
        ServerPlayer player = event.getPlayer();
        if (player == null) return;
        Level level = player.level();
        if (guard.shouldBypass(player)) return;
        BlockPos pos = player.blockPosition();
        ProtectedZone zone = zoneAt(level, pos);
        if (zone != null && guard.isZoneMember(player, zone)) return;
        if (!guard.isZoneDenying(level, pos, BuiltinFlags.SEND_CHAT)) return;
        event.setCanceled(true);
        String zoneName = zone != null ? zone.name() : "(dimension)";
        sendDeny(player, "send_chat", zoneName);
        guard.auditDenied(player, zoneName, pos, BuiltinFlags.SEND_CHAT, "send_chat");
    }

    /**
     * Bloque l'execution de commandes slash selon 2 modes :
     *  - EXEC_COMMAND=deny -> bloque TOUTES les commandes (sauf /ag)
     *  - Sinon, si EXEC_COMMAND_BLACKLIST non vide -> bloque les commandes listees
     * Les deux modes coexistent : deny bloque tout, la blacklist affine.
     * Notes : la blacklist par liste ne fonctionne que sur une zone (pas de semantique dim).
     * EXEC_COMMAND peut etre defini au niveau dimension -> applique partout hors zone.
     */
    public void onCommand(CommandEvent event) {
        Entity sender = event.getParseResults().getContext().getSource().getEntity();
        if (!(sender instanceof ServerPlayer player)) return;
        Level level = player.level();
        if (guard.shouldBypass(player)) return;
        BlockPos pos = player.blockPosition();
        ProtectedZone zone = zoneAt(level, pos);
        if (zone != null && guard.isZoneMember(player, zone)) return;

        String rawCmd = event.getParseResults().getReader().getString();
        String firstToken = canonical(extractCommandToken(rawCmd), null);
        // Exception : toujours autoriser les commandes ArcadiaGuard (anti lock-out admin).
        if (firstToken.equals("ag") || firstToken.equals("arcadiaguard")) return;

        String zoneName = zone != null ? zone.name() : "(dimension)";
        boolean denyAll = guard.isZoneDenying(level, pos, BuiltinFlags.EXEC_COMMAND);

        if (denyAll) {
            event.setCanceled(true);
            sendDeny(player, "exec_command", zoneName);
            guard.auditDenied(player, zoneName, pos, BuiltinFlags.EXEC_COMMAND, "exec_command");
            return;
        }

        // Mode blacklist : liste resolue zone -> parent -> dimension.
        java.util.List<String> blacklist = guard.resolveListAt(level, pos, BuiltinFlags.EXEC_COMMAND_BLACKLIST);
        if (blacklist.isEmpty()) return;
        var dispatcher = player.server.getCommands().getDispatcher();
        java.util.List<java.util.List<String>> executed = commandChainTokens(rawCmd, dispatcher);
        for (String entry : blacklist) {
            java.util.List<String> entryTokens = tokens(entry.trim(), dispatcher);
            if (entryTokens.isEmpty()) continue;
            for (java.util.List<String> cmdTokens : executed) {
                if (startsWithTokens(cmdTokens, entryTokens)) {
                    String cmd = cmdTokens.get(0);
                    event.setCanceled(true);
                    sendDeny(player, "exec_command_blacklist", cmd);
                    guard.auditDenied(player, zoneName, pos,
                        BuiltinFlags.EXEC_COMMAND, "exec_command:" + cmd);
                    return;
                }
            }
        }
    }

    /** Vrai si {@code cmd} commence par tous les tokens complets de {@code prefix}. */
    static boolean startsWithTokens(java.util.List<String> cmd, java.util.List<String> prefix) {
        if (prefix.size() > cmd.size()) return false;
        for (int i = 0; i < prefix.size(); i++) {
            if (!cmd.get(i).equals(prefix.get(i))) return false;
        }
        return true;
    }

    /** Tokens d'une commande : le 1er est canonique (namespace retire, alias resolu), minuscules. */
    private static java.util.List<String> tokens(String raw,
            com.mojang.brigadier.CommandDispatcher<?> dispatcher) {
        String s = raw.trim();
        if (s.startsWith("/")) s = s.substring(1);
        java.util.List<String> out = new java.util.ArrayList<>();
        if (s.isEmpty()) return out;
        for (String t : s.toLowerCase(java.util.Locale.ROOT).split("\\s+")) {
            if (!t.isEmpty()) out.add(t);
        }
        if (!out.isEmpty()) out.set(0, canonical(out.get(0), dispatcher));
        return out;
    }

    /**
     * Commandes effectivement executees : la commande racine, puis pour chaque
     * {@code execute ... run <cmd>} ou {@code return run <cmd>} la commande apres {@code run}
     * (recursif). Chaque nom est canonique (namespace retire, alias Brigadier resolu).
     */
    static java.util.List<String> commandChain(String raw,
            com.mojang.brigadier.CommandDispatcher<?> dispatcher) {
        java.util.List<String> out = new java.util.ArrayList<>();
        for (java.util.List<String> t : commandChainTokens(raw, dispatcher)) out.add(t.get(0));
        return out;
    }

    /** Comme {@link #commandChain} mais chaque commande est la liste complete de ses tokens. */
    static java.util.List<java.util.List<String>> commandChainTokens(String raw,
            com.mojang.brigadier.CommandDispatcher<?> dispatcher) {
        java.util.List<java.util.List<String>> out = new java.util.ArrayList<>();
        java.util.List<String> cur = tokens(raw, dispatcher);
        for (int guardLoop = 0; guardLoop < 16 && !cur.isEmpty(); guardLoop++) {
            out.add(cur);
            String name = cur.get(0);
            int run;
            if (name.equals("execute")) {
                run = cur.indexOf("run");
            } else if (name.equals("return") && cur.size() > 1 && cur.get(1).equals("run")) {
                run = 1;
            } else {
                break;
            }
            if (run < 0 || run + 1 >= cur.size()) break;
            java.util.List<String> next = new java.util.ArrayList<>(cur.subList(run + 1, cur.size()));
            next.set(0, canonical(next.get(0), dispatcher));
            cur = next;
        }
        return out;
    }

    /** Retire le namespace ({@code minecraft:tp} -> {@code tp}) et suit la redirection Brigadier. */
    static String canonical(String token, com.mojang.brigadier.CommandDispatcher<?> dispatcher) {
        int colon = token.indexOf(':');
        String name = colon >= 0 ? token.substring(colon + 1) : token;
        if (dispatcher == null) return name;
        var node = dispatcher.getRoot().getChild(name);
        for (int i = 0; node != null && node.getRedirect() != null && i < 8; i++) {
            var target = node.getRedirect();
            if (target == dispatcher.getRoot() || target.getName().isEmpty()) break;
            name = target.getName();
            node = target;
        }
        return name;
    }

    /** Extrait le 1er token d'une commande "/tp Steve 0 0 0" -> "tp". */
    static String extractCommandToken(String raw) {
        int start = raw.startsWith("/") ? 1 : 0;
        int end = raw.length();
        for (int i = start; i < raw.length(); i++) {
            char c = raw.charAt(i);
            if (c == ' ' || c == '\t') { end = i; break; }
        }
        return raw.substring(start, end).toLowerCase(java.util.Locale.ROOT);
    }

    /** Overload simple pour messages non-parametres. */
    private static void sendDeny(ServerPlayer player, String key) {
        sendDeny(player, key, null);
    }

    /**
     * Dispatch d'un message actionbar. Si {@code zoneName != null} le nom est passe comme
     * argument {@code %1$s} — les lang keys peuvent l'utiliser pour afficher "dans la zone X".
     */
    private static void sendDeny(ServerPlayer player, String key, String zoneName) {
        Component msg = zoneName != null
            ? Component.translatable("arcadiaguard.message." + key, zoneName)
            : Component.translatable("arcadiaguard.message." + key);
        player.displayClientMessage(msg.copy().withStyle(ChatFormatting.RED), true);
    }
}
