package com.arcadia.arcadiaguard.mixinplugin;

import java.util.List;
import java.util.Set;
import org.objectweb.asm.tree.ClassNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.spongepowered.asm.mixin.extensibility.IMixinConfigPlugin;
import org.spongepowered.asm.mixin.extensibility.IMixinInfo;

/**
 * Diagnostic uniquement : loggue chaque mixin ArcadiaGuard applique a sa cible.
 * Avec defaultRequire=0 une injection qui ne trouve pas son point d'ancrage est ignoree
 * sans bruit ; un mixin absent de ces logs n'a pas ete applique (cible jamais chargee
 * ou mod absent). Ne change rien au comportement des mixins.
 */
public final class ArcadiaGuardMixinPlugin implements IMixinConfigPlugin {

    private static final Logger LOG = LoggerFactory.getLogger("ArcadiaGuard/Mixins");

    @Override public void onLoad(String mixinPackage) {}
    @Override public String getRefMapperConfig() { return null; }
    @Override public boolean shouldApplyMixin(String targetClassName, String mixinClassName) { return true; }
    @Override public void acceptTargets(Set<String> myTargets, Set<String> otherTargets) {}
    @Override public List<String> getMixins() { return null; }
    @Override public void preApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) {}

    @Override
    public void postApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) {
        LOG.info("[ArcadiaGuard] mixin {} applied to {}", simple(mixinClassName), targetClassName);
    }

    private static String simple(String fqcn) {
        int i = fqcn.lastIndexOf('.');
        return i < 0 ? fqcn : fqcn.substring(i + 1);
    }
}
