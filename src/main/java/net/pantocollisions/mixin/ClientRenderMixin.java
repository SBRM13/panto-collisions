package net.pantocollisions.mixin;

import net.minecraft.client.render.VertexConsumerProvider;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.util.math.RotationAxis;
import net.pantocollisions.CollisionConfig;
import net.pantocollisions.PantoCollisionsClient;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import pico.Pico;

@Mixin(targets = "pico.Client$Render", remap = false)
public abstract class ClientRenderMixin {
    @Inject(method = "render", at = @At("HEAD"))
    private void pantoCollisions$applyDeformation(
            Pico car,
            float yaw,
            float tickDelta,
            MatrixStack matrices,
            VertexConsumerProvider provider,
            int light,
            CallbackInfo ci
    ) {
        PantoCollisionsClient.ClientDamageState state = PantoCollisionsClient.getState(car.getId());
        matrices.push();

        if (state.damageHits() <= 0 && !state.wrecked()) {
            return;
        }

        float dent = Math.min(1.0f, state.damageHits() / (float) CollisionConfig.MAX_DAMAGE_HITS);

        // Короткая визуальная тряска сразу после удара
        long elapsed = System.currentTimeMillis() - state.lastImpactTimeMs();
        float shake = 0f;
        if (elapsed >= 0 && elapsed < 320L) {
            float fade = 1.0f - (elapsed / 320.0f);
            shake = (float) Math.sin(elapsed * 0.09) * fade * 0.06f;
        }

        float scaleX = 1.0f + dent * 0.08f + shake;
        float scaleY = 1.0f - dent * 0.11f;
        float scaleZ = 1.0f - dent * 0.16f - shake;
        float sinkY = state.wrecked() ? -0.09f : -dent * 0.025f;

        if (state.wrecked()) {
            // Сгоревший остов заметно сильнее сплющен и перекошен
            scaleX *= 1.04f;
            scaleY *= 0.84f;
            scaleZ *= 0.86f;
        }

        // Применяем перекос кузова вокруг центра машины
        matrices.translate(0.0, 0.55 + sinkY, 0.0);
        matrices.multiply(RotationAxis.POSITIVE_Y.rotationDegrees(-car.getYaw(tickDelta)));
        matrices.multiply(RotationAxis.POSITIVE_X.rotationDegrees(state.dentPitch()));
        matrices.multiply(RotationAxis.POSITIVE_Z.rotationDegrees(state.dentRoll()));
        matrices.scale(scaleX, scaleY, scaleZ);
        matrices.multiply(RotationAxis.POSITIVE_Y.rotationDegrees(car.getYaw(tickDelta)));
        matrices.translate(0.0, -0.55, 0.0);
    }

    @Inject(method = "render", at = @At("TAIL"))
    private void pantoCollisions$popDeformation(
            Pico car,
            float yaw,
            float tickDelta,
            MatrixStack matrices,
            VertexConsumerProvider provider,
            int light,
            CallbackInfo ci
    ) {
        matrices.pop();
    }
}
