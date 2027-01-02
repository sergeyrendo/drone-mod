package dev.kvn.mixin;

import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.MeshData;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** Hand over the sorted indices. The mesh still owns and releases them. */
@Mixin(MeshData.class)
public interface SmokeMeshAccess {
    @Accessor("indexBuffer") void kvn$indices(ByteBufferBuilder.Result indices);
}
