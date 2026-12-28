package dev.kvn.mixin;

import net.neoforged.fml.loading.LoadingModList;
import org.objectweb.asm.tree.ClassNode;
import org.spongepowered.asm.mixin.extensibility.IMixinConfigPlugin;
import org.spongepowered.asm.mixin.extensibility.IMixinInfo;

import java.util.List;
import java.util.Set;

/** Sodium replaces setupRender and its section dispatcher before our camera hooks run. */
public final class KvnMixinPlugin implements IMixinConfigPlugin {
    @Override public boolean shouldApplyMixin(String target, String mixin) {
        if (mixin.contains(".Voxy")) return LoadingModList.get().getModFileById("voxy")!=null;
        if (mixin.endsWith(".SodiumScorchMixin") || mixin.endsWith(".SodiumQuadAccess")) {
            return LoadingModList.get().getModFileById("sodium") != null;
        }
        if (mixin.endsWith(".TerrainScorchMixin")) {
            return LoadingModList.get().getModFileById("sodium") == null;
        }
        if (mixin.endsWith(".TraumaSwiftMixin")) {
            return LoadingModList.get().getModFileById("voxeltrauma") != null;
        }
        if (mixin.endsWith(".CameraTerrainMixin") || mixin.endsWith(".CameraSectionMixin")) {
            return LoadingModList.get().getModFileById("sodium")==null;
        }
        return true;
    }

    @Override public void onLoad(String pkg) {}
    @Override public String getRefMapperConfig() { return null; }
    @Override public void acceptTargets(Set<String> mine, Set<String> others) {}
    @Override public List<String> getMixins() { return null; }
    @Override public void preApply(String name, ClassNode node, String mixin, IMixinInfo info) {}
    @Override public void postApply(String name, ClassNode node, String mixin, IMixinInfo info) {}
}
