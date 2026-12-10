package com.arcadia.arcadiaguard.handler;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.arcadia.arcadiaguard.flag.BuiltinFlags;
import java.util.List;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.entity.item.PrimedTnt;
import net.minecraft.world.entity.npc.Villager;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** Classement spawn/mob-damage par MobCategory, flag d'explosion, refresh des effets. */
class EntityCategoryFlagTest {

    @BeforeAll
    static void bootstrap() throws Exception {
        Class<?> lmlClass = Class.forName("net.neoforged.fml.loading.LoadingModList");
        lmlClass.getMethod("of", List.class, List.class, List.class, List.class, java.util.Map.class)
            .invoke(null, List.of(), List.of(), List.of(), List.of(), java.util.Map.of());
        net.minecraft.SharedConstants.tryDetectVersion();
        net.minecraft.server.Bootstrap.bootStrap();
    }

    @Test
    void categories_mapToSpawnFlags() {
        assertSame(BuiltinFlags.MONSTER_SPAWN, EntityEventHandler.categoryFlagFor(MobCategory.MONSTER));
        for (MobCategory c : List.of(MobCategory.CREATURE, MobCategory.AMBIENT, MobCategory.AXOLOTLS,
                MobCategory.WATER_CREATURE, MobCategory.WATER_AMBIENT, MobCategory.UNDERGROUND_WATER_CREATURE)) {
            assertSame(BuiltinFlags.ANIMAL_SPAWN, EntityEventHandler.categoryFlagFor(c), c.name());
        }
        assertNull(EntityEventHandler.categoryFlagFor(MobCategory.MISC));
    }

    @Test
    void moddedMiscMob_fallsBackOnInterfaces() {
        net.minecraft.world.entity.monster.Zombie z = mock(net.minecraft.world.entity.monster.Zombie.class);
        when(z.getType()).thenReturn((EntityType) EntityType.ARMOR_STAND); // categorie MISC
        assertSame(BuiltinFlags.MONSTER_SPAWN, EntityEventHandler.typeFlagFor(z));
        net.minecraft.world.entity.animal.Cow c = mock(net.minecraft.world.entity.animal.Cow.class);
        when(c.getType()).thenReturn((EntityType) EntityType.ARMOR_STAND);
        assertSame(BuiltinFlags.ANIMAL_SPAWN, EntityEventHandler.typeFlagFor(c));
    }

    @Test
    void tamedOrNamedMob_isProtectedFromSpawnRules() {
        net.minecraft.world.entity.animal.Wolf w = mock(net.minecraft.world.entity.animal.Wolf.class);
        when(w.isTame()).thenReturn(true);
        assertTrue(EntityEventHandler.isProtectedFromSpawnRules(w));
        net.minecraft.world.entity.monster.Zombie z = mock(net.minecraft.world.entity.monster.Zombie.class);
        assertFalse(EntityEventHandler.isProtectedFromSpawnRules(z));
        when(z.hasCustomName()).thenReturn(true);
        assertTrue(EntityEventHandler.isProtectedFromSpawnRules(z));
    }

    @Test
    void villager_mapsToVillagerSpawn() {
        Villager v = mock(Villager.class);
        when(v.getType()).thenReturn((EntityType) EntityType.VILLAGER);
        assertSame(BuiltinFlags.VILLAGER_SPAWN, EntityEventHandler.typeFlagFor(v));
    }

    @Test
    void explosionWithoutSource_isBlockExplosion() {
        assertSame(BuiltinFlags.BLOCK_EXPLOSION, EntityEventHandler.explosionFlagFor(null));
        assertSame(BuiltinFlags.TNT_EXPLOSION, EntityEventHandler.explosionFlagFor(mock(PrimedTnt.class)));
    }

    @Test
    void effectRefresh_onlyWhenAbsentOrExpiring() {
        assertTrue(EntityEventHandler.needsEffectRefresh(-1, false));
        assertTrue(EntityEventHandler.needsEffectRefresh(10, true));
        assertFalse(EntityEventHandler.needsEffectRefresh(40, true));
        assertTrue(EntityEventHandler.needsEffectRefresh(200, false));
    }
}
