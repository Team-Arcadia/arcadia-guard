package com.arcadia.arcadiaguard.handler;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import java.util.List;
import org.junit.jupiter.api.Test;

class CommandNormalizationTest {

    private static CommandDispatcher<Object> dispatcher() {
        CommandDispatcher<Object> d = new CommandDispatcher<>();
        var teleport = d.register(LiteralArgumentBuilder.literal("teleport").executes(c -> 1));
        d.register(LiteralArgumentBuilder.literal("tp").redirect(teleport));
        d.register(LiteralArgumentBuilder.literal("execute").executes(c -> 1));
        return d;
    }

    @Test
    void stripsNamespaceAndResolvesAlias() {
        var d = dispatcher();
        assertEquals("teleport", VanillaExtraHandler.canonical("minecraft:tp", d));
        assertEquals("teleport", VanillaExtraHandler.canonical("tp", d));
        assertEquals("give", VanillaExtraHandler.canonical("minecraft:give", d));
    }

    @Test
    void inspectsExecuteRun() {
        var d = dispatcher();
        assertEquals(List.of("execute", "teleport"),
            VanillaExtraHandler.commandChain("/execute as @s at @s run minecraft:tp ~ ~10 ~", d));
        assertEquals(List.of("execute", "execute", "teleport"),
            VanillaExtraHandler.commandChain("execute as @a run execute at @s run tp ~ ~ ~", d));
        assertEquals(List.of("teleport"), VanillaExtraHandler.commandChain("/tp Steve 0 0 0", d));
    }

    @Test
    void inspectsReturnRun() {
        var d = dispatcher();
        assertEquals(List.of("return", "teleport"),
            VanillaExtraHandler.commandChain("/return run tp Steve 0 0 0", d));
        assertEquals(List.of("execute", "return", "teleport"),
            VanillaExtraHandler.commandChain("execute as @a run return run minecraft:tp ~ ~ ~", d));
        assertEquals(List.of("return"), VanillaExtraHandler.commandChain("return 1", d));
    }

    @Test
    void blacklistMatchesTokenPrefix() {
        var d = dispatcher();
        var join = VanillaExtraHandler.commandChainTokens("/team join red Steve", d).get(0);
        var modify = VanillaExtraHandler.commandChainTokens("/team modify red color blue", d).get(0);
        var entry = List.of("team", "join");
        assertEquals(true, VanillaExtraHandler.startsWithTokens(join, entry));
        assertEquals(false, VanillaExtraHandler.startsWithTokens(modify, entry));
        assertEquals(true, VanillaExtraHandler.startsWithTokens(modify, List.of("team")));
        assertEquals(false, VanillaExtraHandler.startsWithTokens(List.of("team"), entry));
    }
}
