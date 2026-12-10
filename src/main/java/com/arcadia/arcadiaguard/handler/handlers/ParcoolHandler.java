package com.arcadia.arcadiaguard.handler.handlers;

import com.arcadia.arcadiaguard.flag.BuiltinFlags;
import com.arcadia.arcadiaguard.guard.GuardService;
import com.arcadia.arcadiaguard.handler.HandlerRegistry.DynamicEventHandler;
import com.arcadia.arcadiaguard.zone.ProtectedZone;
import java.util.Optional;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.bus.api.Event;
import net.neoforged.bus.api.ICancellableEvent;

/**
 * Blocks parkour actions (ParCool mod) inside protected zones when PARCOOL_ACTIONS=deny.
 *
 * <p>Intercepts {@code ParCoolActionEvent.TryToStart} — the canonical pre-start event.
 *
 * <p>Uses DynamicEventHandler so registration is silently skipped if ParCool is absent.
 */
public final class ParcoolHandler implements DynamicEventHandler {

    // ParCool 4.x (ex. 1.21.1-4.0.2.0) : package api.action ; ancien package api.unstable.action en repli.
    static final String[] EVENT_CLASSES = {
        "com.alrex.parcool.api.action.ParCoolActionEvent$TryToStart",
        "com.alrex.parcool.api.unstable.action.ParCoolActionEvent$TryToStart",
    };

    private final GuardService guardService;

    public ParcoolHandler(GuardService guardService) {
        this.guardService = guardService;
    }

    @Override
    public String eventClassName() {
        ClassLoader cl = ParcoolHandler.class.getClassLoader();
        for (String name : EVENT_CLASSES) {
            try {
                Class.forName(name, false, cl);
                return name;
            } catch (ClassNotFoundException | LinkageError ignored) {
                // essaie le suivant
            }
        }
        return EVENT_CLASSES[0]; // aucun trouve : registerDynamic loggue le WARN
    }

    @Override
    public String modId() { return "parcool"; }

    @Override
    public void handle(Event event) {
        ServerPlayer player = extractPlayer(event);
        if (player == null) return;
        if (guardService.shouldBypass(player)) return;

        var pos = player.blockPosition();
        Optional<ProtectedZone> zoneOpt = guardService.zoneManager().findZoneContaining(player.serverLevel(), pos)
            .map(z -> (ProtectedZone) z);
        if (zoneOpt.isPresent() && guardService.isZoneMember(player, zoneOpt.get())) return;
        if (!guardService.isZoneDenying(player.serverLevel(), pos, BuiltinFlags.PARCOOL_ACTIONS)) return;

        if (event instanceof ICancellableEvent c) c.setCanceled(true);
        // Message gere une fois par PlayerEventHandler (throttle MSG_THROTTLE_MS, via chat).
        // Ici pas d'actionbar car l'event fire chaque tick -> message permanent sinon.
    }

    private static ServerPlayer extractPlayer(Event event) {
        try {
            Object player = event.getClass().getMethod("getPlayer").invoke(event);
            return player instanceof ServerPlayer sp ? sp : null;
        } catch (Exception e) {
            return null;
        }
    }
}
