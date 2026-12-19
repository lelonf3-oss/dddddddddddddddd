package com.pearlitems.mixin;

import com.pearlitems.PearlItems;
import net.minecraft.entity.projectile.thrown.EnderPearlEntity;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.World;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(EnderPearlEntity.class)
public abstract class EnderPearlEntityMixin {
    /** Replace the teleport: the owner stays where they are, their items fly to the landing spot. */
    @Inject(method = "onCollision", at = @At("HEAD"), cancellable = true)
    private void pearlitems$onCollision(HitResult hit, CallbackInfo ci) {
        EnderPearlEntity self = (EnderPearlEntity) (Object) this;
        World world = self.getWorld();
        if (world.isClient) return;
        if (!(self.getOwner() instanceof ServerPlayerEntity player) || player.getWorld() != world) return;

        Vec3d target = hit.getPos();
        if (hit instanceof BlockHitResult bhr) {
            target = target.add(Vec3d.of(bhr.getSide().getVector()).multiply(0.35));
        }
        PearlItems.start(player, target.add(0, 0.2, 0), PearlItems.pathOf(self));
        self.discard();
        ci.cancel();
    }
}
