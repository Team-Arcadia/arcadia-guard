package com.arcadia.arcadiaguard.handler;

import com.arcadia.arcadiaguard.api.flag.BooleanFlag;
import com.arcadia.arcadiaguard.flag.BuiltinFlags;
import com.arcadia.arcadiaguard.guard.GuardService;
import com.arcadia.arcadiaguard.zone.ProtectedZone;
import net.minecraft.core.BlockPos;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.animal.Animal;
import net.minecraft.world.entity.item.PrimedTnt;
import net.minecraft.world.entity.monster.Creeper;
import net.minecraft.world.entity.vehicle.MinecartTNT;
import net.minecraft.world.entity.monster.Monster;
import net.minecraft.world.entity.npc.AbstractVillager;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.event.entity.living.FinalizeSpawnEvent;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.entity.living.LivingFallEvent;
import net.neoforged.neoforge.event.entity.living.LivingIncomingDamageEvent;
import net.neoforged.neoforge.event.level.ExplosionEvent;
import net.neoforged.neoforge.event.tick.EntityTickEvent;

public final class EntityEventHandler {

    private final GuardService guard;

    public EntityEventHandler(GuardService guard) {
        this.guard = guard;
    }

    public void onLivingIncomingDamage(LivingIncomingDamageEvent event) {
        LivingEntity victim = event.getEntity();
        Level level = victim.level();
        if (level.isClientSide()) return;

        // H-P2: single zone lookup; subsequent flag checks use the already-resolved zone.
        // Si hors zone, on peut quand meme declencher sur un dim flag -> fallback sur la
        // variante level-aware isZoneDenying(level, pos, flag) qui gere ce cas.
        BlockPos vpos = victim.blockPosition();
        var zoneIZoneOpt = guard.zoneManager().findZoneContaining(level, vpos);
        ProtectedZone zone = zoneIZoneOpt.map(z -> (ProtectedZone) z).orElse(null);
        String zoneName = zone != null ? zone.name() : "(dimension)";

        Entity attacker = event.getSource().getEntity();

        // Defense en profondeur : degats d'explosion sur une entite dans une zone qui refuse
        // le flag d'explosion correspondant. Le chemin vanilla passe deja par Detonate (liste
        // filtree), mais des mods d'explosion (ex. Explosion Overhaul) appliquent leurs propres
        // degats ; on bloque donc aussi au niveau des degats. Feux d'artifice exclus (pas une
        // Explosion, comportement PvP inchange).
        BooleanFlag explosionFlag = explosionFlagForDamage(
            event.getSource().is(net.minecraft.tags.DamageTypeTags.IS_EXPLOSION),
            event.getSource().is(net.minecraft.world.damagesource.DamageTypes.FIREWORKS),
            event.getSource().getDirectEntity());
        if (explosionFlag != null && isDenyingHere(zone, level, vpos, explosionFlag)) {
            event.setCanceled(true);
            return;
        }
        if (victim instanceof Player) {
            if (isDenyingHere(zone, level, vpos, BuiltinFlags.INVINCIBLE)) {
                event.setCanceled(true);
                if (attacker instanceof ServerPlayer sp) {
                    guard.auditDenied(sp, zoneName, vpos, BuiltinFlags.INVINCIBLE, "invincible");
                }
                return;
            }
            if (attacker instanceof ServerPlayer attackerSp) {
                if (isDenyingHere(zone, level, vpos, BuiltinFlags.PVP)) {
                    event.setCanceled(true);
                    guard.auditDenied(attackerSp, zoneName, vpos, BuiltinFlags.PVP, "pvp");
                    return;
                }
            }
            // mob-attack-player : ciblé sur attacker = Mob (laisse passer chute, lave, etc.)
            // Distinct de player-damage qui bloque toutes les sources.
            if (attacker instanceof Mob && isDenyingHere(zone, level, vpos, BuiltinFlags.MOB_ATTACK_PLAYER)) {
                event.setCanceled(true);
                return;
            }
            if (isDenyingHere(zone, level, vpos, BuiltinFlags.PLAYER_DAMAGE)) {
                event.setCanceled(true);
                if (attacker instanceof ServerPlayer sp) {
                    guard.auditDenied(sp, zoneName, vpos, BuiltinFlags.PLAYER_DAMAGE, "player_damage");
                }
            }
        } else {
            // Convention GUI : "ON" (vert) = value=false = protection active
            // → on utilise isZoneDenying comme tous les autres flags (cohérence sémantique).
            if (victim instanceof Animal && isDenyingHere(zone, level, vpos, BuiltinFlags.ANIMAL_INVINCIBLE)) {
                event.setCanceled(true);
                if (attacker instanceof ServerPlayer sp) {
                    guard.auditDenied(sp, zoneName, vpos, BuiltinFlags.ANIMAL_INVINCIBLE, "animal_invincible");
                }
                return;
            }
            // mob-damage : meme classement par categorie que le spawn (monstres + animaux).
            BooleanFlag cat = categoryFlagFor(victim);
            if (cat == null) return;
            if (isDenyingHere(zone, level, vpos, BuiltinFlags.MOB_DAMAGE)) {
                event.setCanceled(true);
                if (attacker instanceof ServerPlayer sp) {
                    guard.auditDenied(sp, zoneName, vpos, BuiltinFlags.MOB_DAMAGE, "mob_damage");
                }
            }
        }
    }

    /**
     * Helper : teste un flag a la position donnee en utilisant la zone deja resolue si dispo,
     * sinon fait un fallback dim via la variante level-aware. Evite un 2e findZone quand on a
     * deja la zone en main.
     */
    private boolean isDenyingHere(ProtectedZone zone, Level level, BlockPos pos, BooleanFlag flag) {
        return zone != null
            ? guard.isZoneDenying(zone, flag, level)
            : guard.isZoneDenying(level, pos, flag);
    }

    /**
     * Filet de sécurité contre les bypasses {@code entity.kill()} et {@code setHealth(0)} qui
     * sautent {@link LivingIncomingDamageEvent}. Restaure la vie à 1 PV pour les flags
     * d'invincibilité (joueur / animal). Les autres flags (PVP, MOB_DAMAGE) ne sont pas
     * traités ici car leur sémantique ne couvre pas explicitement le kill direct.
     */
    public void onLivingDeath(LivingDeathEvent event) {
        if (event.isCanceled()) return;
        LivingEntity victim = event.getEntity();
        Level level = victim.level();
        if (level.isClientSide()) return;
        BlockPos vpos = victim.blockPosition();
        var zoneOpt = guard.zoneManager().findZoneContaining(level, vpos);
        ProtectedZone zone = zoneOpt.map(z -> (ProtectedZone) z).orElse(null);

        if (victim instanceof Player) {
            if (isDenyingHere(zone, level, vpos, BuiltinFlags.INVINCIBLE)) {
                event.setCanceled(true);
                if (victim.getHealth() <= 0f) victim.setHealth(1f);
            }
        } else if (victim instanceof Animal) {
            if (isDenyingHere(zone, level, vpos, BuiltinFlags.ANIMAL_INVINCIBLE)) {
                event.setCanceled(true);
                if (victim.getHealth() <= 0f) victim.setHealth(1f);
            }
        }
    }

    public void onLivingFall(LivingFallEvent event) {
        // Listener enregistre avec receiveCancelled=true pour audit ; skip si déjà annulé
        // par un autre mod (Apotheosis featherweight, Curios feather falling…) sinon spam
        // de faux audit log "fall_damage denied" pour des sauts qui n'ont pas pris dégât.
        if (event.isCanceled()) return;
        if (!(event.getEntity() instanceof ServerPlayer player)) return;
        Level level = player.level();
        if (level.isClientSide()) return;
        // R3 : bypass OP/membre pour cohrence avec les autres flags — sinon un OP en
        // mode survie ne peut pas tester fall_damage sans desactiver le flag.
        if (guard.shouldBypass(player)) return;
        BlockPos pos = player.blockPosition();
        // Fallback dim : isZoneDenying(level, pos, flag) gere le cas hors zone.
        if (guard.isZoneDenying(level, pos, BuiltinFlags.FALL_DAMAGE)) {
            event.setCanceled(true);
            String zoneName = guard.zoneManager().findZoneContaining(level, pos)
                .map(z -> ((ProtectedZone) z).name()).orElse("(dimension)");
            guard.auditDenied(player, zoneName, pos, BuiltinFlags.FALL_DAMAGE, "fall_damage");
        }
    }

    /**
     * Listener defensif a priorite LOWEST : si un autre mod (ex. Hominid) a discard()
     * l'entite pendant FinalizeSpawnEvent sans cancel l'event, vanilla continue a tenter
     * d'ajouter l'entite et logue "Tried to add entity X but it was marked as removed
     * already". On cancel l'event a leur place pour faire taire ce spam.
     * <p>Run a part de onMobSpawn (priorite NORMAL) pour ne pas interferer avec notre
     * propre logique de blocage.
     */
    public void onFinalizeSpawnDiscardCleanup(FinalizeSpawnEvent event) {
        // En mode debug, on laisse les warnings 'marked as removed' passer pour visibilite.
        if (com.arcadia.arcadiaguard.config.ArcadiaGuardConfig.DEBUG.get()) return;
        if (event.isSpawnCancelled()) return;
        Mob entity = event.getEntity();
        if (entity != null && entity.isRemoved()) {
            event.setSpawnCancelled(true);
        }
    }

    public void onMobSpawn(FinalizeSpawnEvent event) {
        if (!(event.getLevel() instanceof Level level)) return;
        if (level.isClientSide()) return;
        Mob entity = event.getEntity();
        net.minecraft.core.BlockPos pos = entity.blockPosition();
        if (isSpawnDenied(level, pos, entity)) event.setSpawnCancelled(true);
    }

    /**
     * Regles de spawn communes a FinalizeSpawnEvent et EntityJoinLevelEvent :
     * 0) allowlist (si non vide, override tout), 1) mob-spawn, 2) blacklist par id,
     * 3) flag par categorie (monster/animal/villager).
     */
    private boolean isSpawnDenied(Level level, BlockPos pos, Mob mob) {
        var entityKey = net.minecraft.core.registries.BuiltInRegistries.ENTITY_TYPE.getKey(mob.getType());
        // Zone resolue une seule fois pour les 4 lookups.
        ProtectedZone zone = guard.zoneManager().findZoneContaining(level, pos)
            .filter(z -> z instanceof ProtectedZone).map(z -> (ProtectedZone) z).orElse(null);
        if (entityKey != null) {
            java.util.List<String> allowlist = resolveListIn(zone, level, BuiltinFlags.MOB_SPAWN_ALLOWLIST);
            if (!allowlist.isEmpty()) return !matchesMobList(allowlist, entityKey);
        }
        if (isDenyingIn(zone, level, BuiltinFlags.MOB_SPAWN)) return true;
        if (entityKey != null) {
            java.util.List<String> blacklist = resolveListIn(zone, level, BuiltinFlags.MOB_SPAWN_LIST);
            if (!blacklist.isEmpty() && matchesMobList(blacklist, entityKey)) return true;
        }
        BooleanFlag typeFlag = typeFlagFor(mob);
        return typeFlag != null && isDenyingIn(zone, level, typeFlag);
    }

    /** Flag booleen pour une zone deja resolue (null = hors zone : flags de dimension). */
    private boolean isDenyingIn(ProtectedZone zone, Level level, BooleanFlag flag) {
        if (zone != null) return guard.isZoneDenying(zone, flag, level);
        if (guard.isFrequencyDisabled(flag)) return false;
        String dimKey = com.arcadia.arcadiaguard.util.DimensionUtils.keyOf(level);
        return com.arcadia.arcadiaguard.flag.FlagValues.coerce(flag, dimFlags(level).get(flag.id()),
                "dimension '" + dimKey + "'").map(v -> !v).orElse(false);
    }

    /** Meme semantique que GuardService.resolveListAt, sans re-resoudre la zone. */
    @SuppressWarnings("unchecked")
    private java.util.List<String> resolveListIn(ProtectedZone zone, Level level,
            com.arcadia.arcadiaguard.api.flag.ListFlag flag) {
        if (zone != null) {
            if (!zone.enabled()) return java.util.List.of();
            java.util.function.Function<String, java.util.Optional<ProtectedZone>> lookup = name ->
                (java.util.Optional<ProtectedZone>) (java.util.Optional<?>) guard.zoneManager().get(level, name);
            return com.arcadia.arcadiaguard.flag.FlagResolver.resolveOptional(zone, flag, lookup,
                dim -> com.arcadia.arcadiaguard.ArcadiaGuard.dimFlagStore().flags(dim))
                .orElse(java.util.List.of());
        }
        Object raw = dimFlags(level).get(flag.id());
        if (raw instanceof java.util.List<?> list) {
            java.util.List<String> out = new java.util.ArrayList<>();
            for (Object o : list) if (o instanceof String s) out.add(s);
            return out;
        }
        return java.util.List.of();
    }

    private static java.util.Map<String, Object> dimFlags(Level level) {
        var m = com.arcadia.arcadiaguard.ArcadiaGuard.dimFlagStore()
            .flags(com.arcadia.arcadiaguard.util.DimensionUtils.keyOf(level));
        return m == null ? java.util.Map.of() : m;
    }

    /**
     * Flag de spawn par categorie : villageois, sinon MobCategory de l'EntityType,
     * sinon repli (mobs moddes en MISC) : Enemy -> monster, Animal -> animal.
     */
    static BooleanFlag typeFlagFor(Mob mob) {
        if (mob instanceof AbstractVillager) return BuiltinFlags.VILLAGER_SPAWN;
        return categoryFlagFor(mob);
    }

    /** Categorie de l'EntityType, avec repli par interface pour les mobs moddes. */
    static BooleanFlag categoryFlagFor(Entity entity) {
        BooleanFlag f = categoryFlagFor(entity.getType().getCategory());
        if (f != null) return f;
        if (entity instanceof net.minecraft.world.entity.monster.Enemy) return BuiltinFlags.MONSTER_SPAWN;
        if (entity instanceof Animal) return BuiltinFlags.ANIMAL_SPAWN;
        return null;
    }

    /** MONSTER → monster-spawn ; categories animales/aquatiques → animal-spawn ; MISC → null. */
    static BooleanFlag categoryFlagFor(net.minecraft.world.entity.MobCategory category) {
        if (category == null) return null;
        return switch (category) {
            case MONSTER -> BuiltinFlags.MONSTER_SPAWN;
            case CREATURE, AMBIENT, AXOLOTLS, WATER_CREATURE, WATER_AMBIENT, UNDERGROUND_WATER_CREATURE ->
                BuiltinFlags.ANIMAL_SPAWN;
            default -> null;
        };
    }

    /**
     * Match un id de mob contre une liste d'entrees. Supporte :
     *   - match exact : "minecraft:zombie"
     *   - wildcard namespace : "mutantmonsters:*" -> tous les mobs du namespace
     *   - wildcard path : "*:zombie" -> zombie de n'importe quel mod
     *   - path seul : "zombie" -> traite comme "minecraft:zombie"
     */
    private static boolean matchesMobList(java.util.List<String> list, net.minecraft.resources.ResourceLocation key) {
        String ns = key.getNamespace();
        String path = key.getPath();
        String full = ns + ":" + path;
        for (String entry : list) {
            if (entry == null || entry.isEmpty()) continue;
            String e = entry.trim().toLowerCase(java.util.Locale.ROOT);
            if (e.isEmpty()) continue;
            // Pas de ':' -> interprete comme minecraft:<path>
            if (!e.contains(":")) e = "minecraft:" + e;
            int sep = e.indexOf(':');
            String en = e.substring(0, sep);
            String ep = e.substring(sep + 1);
            if ("*".equals(en) && "*".equals(ep)) return true;
            if ("*".equals(en) && ep.equalsIgnoreCase(path)) return true;
            if (en.equalsIgnoreCase(ns) && "*".equals(ep)) return true;
            if (e.equalsIgnoreCase(full)) return true;
        }
        return false;
    }

    public void onExplosion(ExplosionEvent.Detonate event) {
        Level level = event.getLevel();
        if (level.isClientSide()) return;
        var affected = event.getAffectedBlocks();
        var affectedEntities = event.getAffectedEntities();
        if (affected.isEmpty() && affectedEntities.isEmpty()) return;
        // P3 : fast-path — explosions dans des dimensions sans zone passent vanilla
        // (gros gain sur mega-TNT avec 10k+ blocs affectes).
        if (!com.arcadia.arcadiaguard.helper.FlagMixinHelper.hasAnyRuleInDim(level)) return;

        var explosion = event.getExplosion();
        Entity exploder = explosion.getDirectSourceEntity();
        BooleanFlag flag;
        // S-H17 T1 : detecter aussi les entites du namespace mutantmonsters
        // (MutantCreeper, CreeperMinion, etc.) comme source creeper.
        boolean isMutantCreeperLike = false;
        if (exploder != null) {
            var entType = net.minecraft.core.registries.BuiltInRegistries.ENTITY_TYPE.getKey(exploder.getType());
            if (entType != null && "mutantmonsters".equals(entType.getNamespace())
                    && entType.getPath().contains("creeper")) {
                isMutantCreeperLike = true;
            }
        }
        // TNT detectee par le type de l'entite source ; sans source → block-explosion.
        flag = explosionFlagFor(exploder);
        if (isMutantCreeperLike) flag = BuiltinFlags.CREEPER_EXPLOSION;
        long now = level.getGameTime();
        recentDetonates.removeIf(m -> m.gameTime() != now);
        recentDetonates.add(new DetonateMark(level, now, explosion.center(),
            explosion.radius() * 2.0 + 2.0, flag));

        // R2 + perf : pre-resoudre la zone a la position d'origine de l'explosion.
        // Si toute la bbox d'explosion est contenue dans cette zone, 1 seul check
        // vs N check par bloc (gros gain sur mega-TNT = 10k+ blocs affectes).
        final BooleanFlag finalFlag = flag;
        net.minecraft.world.phys.Vec3 origin = explosion.center();
        net.minecraft.core.BlockPos originPos = net.minecraft.core.BlockPos.containing(origin);
        var originZoneOpt = guard.zoneManager().findZoneContaining(level, originPos);
        if (originZoneOpt.isPresent()
                && originZoneOpt.get() instanceof ProtectedZone originZone
                && explosionBboxInsideZone(affected, affectedEntities, originZone)
                && !otherZoneIntersects(level, originZone, affected, affectedEntities)) {
            // Fast-path : toute l'explosion est dans la meme zone, 1 seul check.
            if (guard.isZoneDenying(originZone, finalFlag, level)) {
                affected.clear();
                affectedEntities.clear();
            }
            return;
        }
        // Slow-path : zones multiples ou explosion chevauchante.
        // Un seul passage : decision mise en cache par zone (et hors zone), pas de re-resolution
        // de flag par bloc. removeIf sur ArrayList est lineaire.
        java.util.Map<ProtectedZone, Boolean> perZone = new java.util.IdentityHashMap<>();
        Boolean[] outside = new Boolean[1];
        java.util.function.Predicate<BlockPos> denied = pos -> {
            var z = guard.zoneManager().findZoneContaining(level, pos);
            if (z.isPresent() && z.get() instanceof ProtectedZone pz) {
                return perZone.computeIfAbsent(pz, k -> guard.isZoneDenying(k, finalFlag, level));
            }
            if (outside[0] == null) outside[0] = guard.isZoneDenying(level, pos, finalFlag);
            return outside[0];
        };
        affected.removeIf(denied);
        affectedEntities.removeIf(entity -> denied.test(entity.blockPosition()));
    }

    /** Noms des ancetres (chaine parent) de la zone, pour ignorer sa propre hierarchie. */
    private java.util.Set<String> ancestorNames(Level level, ProtectedZone zone) {
        java.util.Set<String> names = new java.util.HashSet<>();
        String p = zone.parent();
        while (p != null && names.add(p)) {
            var parent = guard.zoneManager().get(level, p);
            p = parent.isPresent() && parent.get() instanceof ProtectedZone pz ? pz.parent() : null;
        }
        return names;
    }

    /** Flag d'explosion selon l'entite source directe (creeper / TNT / autre). */
    static BooleanFlag explosionFlagFor(Entity exploder) {
        if (exploder instanceof Creeper) return BuiltinFlags.CREEPER_EXPLOSION;
        if (exploder instanceof PrimedTnt || exploder instanceof MinecartTNT) {
            return BuiltinFlags.TNT_EXPLOSION;
        }
        return BuiltinFlags.BLOCK_EXPLOSION;
    }

    /**
     * Flag d'explosion a verifier pour un degat, ou null si le degat n'est pas une explosion
     * (ou est un feu d'artifice). Mutant creepers : namespace mutantmonsters + "creeper".
     */
    static BooleanFlag explosionFlagForDamage(boolean isExplosion, boolean isFirework, Entity direct) {
        if (!isExplosion || isFirework) return null;
        if (direct != null && !(direct instanceof Creeper)) {
            var key = net.minecraft.core.registries.BuiltInRegistries.ENTITY_TYPE.getKey(direct.getType());
            if (key != null && "mutantmonsters".equals(key.getNamespace()) && key.getPath().contains("creeper")) {
                return BuiltinFlags.CREEPER_EXPLOSION;
            }
        }
        return explosionFlagFor(direct);
    }

    // ── Blocs tombants issus d'une explosion (Explosion Overhaul "flying blocks") ──────────
    // Des mods convertissent les blocs souffles en FallingBlockEntity qui peuvent retomber
    // dans une zone voisine protegee. Ils sont crees de facon synchrone juste apres Detonate :
    // on marque les FallingBlockEntity qui rejoignent le niveau dans le meme tick, pres du
    // centre de la derniere explosion, puis on les supprime (sans poser le bloc ni drop) s'ils
    // entrent dans une zone qui refuse le flag de cette explosion.

    private record DetonateMark(Level level, long gameTime, net.minecraft.world.phys.Vec3 center,
                                double range, BooleanFlag flag) {}

    // Toutes les explosions du tick courant (plusieurs explosions au meme tick ne s'ecrasent pas).
    private final java.util.List<DetonateMark> recentDetonates = new java.util.ArrayList<>();
    private final java.util.Map<Entity, BooleanFlag> explosionFallingBlocks = new java.util.WeakHashMap<>();

    public void onFallingBlockJoin(EntityJoinLevelEvent event) {
        if (!(event.getEntity() instanceof net.minecraft.world.entity.item.FallingBlockEntity fbe)) return;
        Level level = event.getLevel();
        if (level.isClientSide()) return;
        if (recentDetonates.isEmpty()) return;
        long now = level.getGameTime();
        DetonateMark best = null;
        double bestDist = Double.MAX_VALUE;
        for (DetonateMark mark : recentDetonates) {
            if (mark.level() != level || mark.gameTime() != now) continue;
            double d = fbe.position().distanceTo(mark.center());
            if (d <= mark.range() && d < bestDist) { best = mark; bestDist = d; }
        }
        if (best != null) explosionFallingBlocks.put(fbe, best.flag());
    }

    public void onFallingBlockTick(EntityTickEvent.Pre event) {
        if (explosionFallingBlocks.isEmpty()) return;
        Entity entity = event.getEntity();
        BooleanFlag flag = explosionFallingBlocks.get(entity);
        if (flag == null) return;
        Level level = entity.level();
        if (!entity.isAlive()) { explosionFallingBlocks.remove(entity); return; }
        BlockPos now = entity.blockPosition();
        BlockPos next = BlockPos.containing(entity.position().add(entity.getDeltaMovement()));
        if (guard.isZoneDenying(level, now, flag) || guard.isZoneDenying(level, next, flag)) {
            explosionFallingBlocks.remove(entity);
            entity.discard();
        }
    }

    /**
     * True si une autre zone (ex. sous-zone enfant) intersecte la bbox des blocs/entites affectes :
     * le chemin rapide ne peut alors pas se contenter du check de la zone d'origine.
     */
    private boolean otherZoneIntersects(Level level, ProtectedZone originZone,
            java.util.List<net.minecraft.core.BlockPos> affected, java.util.List<Entity> affectedEntities) {
        int minX = Integer.MAX_VALUE, minY = Integer.MAX_VALUE, minZ = Integer.MAX_VALUE;
        int maxX = Integer.MIN_VALUE, maxY = Integer.MIN_VALUE, maxZ = Integer.MIN_VALUE;
        for (var p : affected) {
            minX = Math.min(minX, p.getX()); maxX = Math.max(maxX, p.getX());
            minY = Math.min(minY, p.getY()); maxY = Math.max(maxY, p.getY());
            minZ = Math.min(minZ, p.getZ()); maxZ = Math.max(maxZ, p.getZ());
        }
        for (var e : affectedEntities) {
            var p = e.blockPosition();
            minX = Math.min(minX, p.getX()); maxX = Math.max(maxX, p.getX());
            minY = Math.min(minY, p.getY()); maxY = Math.max(maxY, p.getY());
            minZ = Math.min(minZ, p.getZ()); maxZ = Math.max(maxZ, p.getZ());
        }
        // Les ancetres de la zone d'origine la contiennent forcement et leurs flags sont deja
        // herites par la resolution de originZone : ils ne doivent pas bloquer le fast-path.
        java.util.Set<String> ancestors = ancestorNames(level, originZone);
        for (var z : guard.zoneManager().zones(level)) {
            if (z == originZone || (z.name() != null && z.name().equals(originZone.name()))) continue;
            if (z.name() != null && ancestors.contains(z.name())) continue;
            if (z.maxX() >= minX && z.minX() <= maxX
             && z.maxY() >= minY && z.minY() <= maxY
             && z.maxZ() >= minZ && z.minZ() <= maxZ) return true;
        }
        return false;
    }

    /** Renvoie true si tous les blocs+entites affectes sont contenus dans la bbox de la zone. */
    private static boolean explosionBboxInsideZone(
            java.util.List<net.minecraft.core.BlockPos> affected,
            java.util.List<Entity> affectedEntities,
            ProtectedZone zone) {
        for (var pos : affected) {
            if (pos.getX() < zone.minX() || pos.getX() > zone.maxX()
             || pos.getY() < zone.minY() || pos.getY() > zone.maxY()
             || pos.getZ() < zone.minZ() || pos.getZ() > zone.maxZ()) return false;
        }
        for (var e : affectedEntities) {
            var p = e.blockPosition();
            if (p.getX() < zone.minX() || p.getX() > zone.maxX()
             || p.getY() < zone.minY() || p.getY() > zone.maxY()
             || p.getZ() < zone.minZ() || p.getZ() > zone.maxZ()) return false;
        }
        return true;
    }

    // Filet de sécurité pour les mods qui spawent des entités via addFreshEntity() en
    // contournant FinalizeSpawnEvent (ex. remplacement de vanilla mobs au vol).
    // FinalizeSpawnEvent annule le spawn avant addFreshEntity → pas de double-traitement
    // pour les spawns naturels déjà bloqués.
    public void onMobJoinLevel(EntityJoinLevelEvent event) {
        if (event.isCanceled()) return;
        if (!(event.getLevel() instanceof Level level)) return;
        if (level.isClientSide()) return;
        if (!(event.getEntity() instanceof Mob mob)) return;
        // Ne jamais supprimer un mob deja sauvegarde (apprivoise, nomme...) au chargement de chunk.
        if (event.loadedFromDisk()) return;
        // Entite qui change de dimension (portail) ou deja "possedee" : ne jamais la supprimer.
        if (isProtectedFromSpawnRules(mob)) return;
        if (!com.arcadia.arcadiaguard.helper.FlagMixinHelper.hasAnyRuleInDim(level)) return;
        BlockPos pos = mob.blockPosition();
        // Mêmes vérifications que onMobSpawn (FinalizeSpawnEvent), pour rattraper les
        // entités spawnées via addFreshEntity() (ex. mod qui remplace un Zombie par un
        // Juggernaut pendant un orage) qui contournent FinalizeSpawnEvent.
        if (isSpawnDenied(level, pos, mob)) {
            event.setCanceled(true);
            mob.discard();
        }
    }

    /** Apprivoisee, nommee, persistante ou avec passager : jamais traitee comme un spawn. */
    static boolean isProtectedFromSpawnRules(Mob mob) {
        if (mob instanceof net.minecraft.world.entity.TamableAnimal t && t.isTame()) return true;
        if (mob instanceof net.minecraft.world.entity.OwnableEntity o && o.getOwnerUUID() != null) return true;
        return mob.hasCustomName() || mob.isPersistenceRequired() || mob.isVehicle();
    }

    public void onAnimalJoinLevel(EntityJoinLevelEvent event) {
        if (event.isCanceled()) return;
        if (!(event.getLevel() instanceof Level level)) return;
        if (level.isClientSide()) return;
        if (!(event.getEntity() instanceof Animal animal)) return;
        if (!com.arcadia.arcadiaguard.helper.FlagMixinHelper.hasAnyRuleInDim(level)) return;
        if (!isAnimalInvincibleAt(level, animal.blockPosition())) return;
        applyInvincibleEffects(animal);
    }

    /**
     * Applies Resistance and Regeneration to animals in zones with ANIMAL_INVINCIBLE=true.
     * Refreshes every 20 ticks with a 40-tick duration so effects never expire between refreshes,
     * closing the damage window both for zone entry (via frontier crossing, no JoinLevelEvent)
     * and for animals whose initial join-level effect expires.
     */
    public void onEntityTick(EntityTickEvent.Post event) {
        if (!(event.getEntity() instanceof Animal animal)) return;
        Level level = animal.level();
        if (level.isClientSide()) return;
        if (animal.tickCount % 20 != 0) return;
        // P2 : fast-path O(1) — skip l'animal si aucune zone dans la dim.
        if (!com.arcadia.arcadiaguard.helper.FlagMixinHelper.hasAnyRuleInDim(level)) return;
        if (!isAnimalInvincibleAt(level, animal.blockPosition())) return;

        applyInvincibleEffects(animal);
    }

    /**
     * Resistance + Regeneration (60 ticks) seulement si l'effet est absent ou va expirer :
     * evite de recreer l'effet a chaque passage. Seuil 25 > periode de refresh (20) : pas de trou.
     */
    private static void applyInvincibleEffects(Animal animal) {
        refreshEffect(animal, MobEffects.DAMAGE_RESISTANCE);
        refreshEffect(animal, MobEffects.REGENERATION);
    }

    private static void refreshEffect(Animal animal,
            net.minecraft.core.Holder<net.minecraft.world.effect.MobEffect> effect) {
        MobEffectInstance cur = animal.getEffect(effect);
        if (needsEffectRefresh(cur == null ? -1 : cur.getDuration(), cur != null && cur.getAmplifier() >= 255)) {
            animal.addEffect(new MobEffectInstance(effect, 60, 255, false, false));
        }
    }

    /** remaining < 0 = effet absent. */
    static boolean needsEffectRefresh(int remaining, boolean fullAmplifier) {
        return remaining < 0 || !fullAmplifier || remaining <= 25;
    }

    /**
     * Retourne true si la zone contenant {@code pos} a la protection animal_invincible
     * active (sémantique GUI : "ON (vert)" = value=false = protection active, cohérent
     * avec le reste des flags via {@link GuardService#isZoneDenying(Level, BlockPos, BooleanFlag)}).
     */
    private boolean isAnimalInvincibleAt(Level level, net.minecraft.core.BlockPos pos) {
        return guard.isZoneDenying(level, pos, BuiltinFlags.ANIMAL_INVINCIBLE);
    }
}
