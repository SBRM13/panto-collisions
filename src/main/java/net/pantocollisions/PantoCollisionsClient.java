package net.pantocollisions;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

public final class PantoCollisionsClient implements ClientModInitializer {
    public record ClientDamageState(
            int damageHits,
            boolean wrecked,
            float dentPitch,
            float dentRoll,
            long lastImpactTimeMs
    ) {
        public static final ClientDamageState CLEAN = new ClientDamageState(0, false, 0f, 0f, 0L);
    }

    private static final Map<Integer, ClientDamageState> STATES = new ConcurrentHashMap<>();

    @Override
    public void onInitializeClient() {
        ClientPlayNetworking.registerGlobalReceiver(PantoCollisions.SyncDamagePayload.ID, (payload, ctx) -> {
            int carId = payload.carId();
            int hits = payload.damageHits();
            boolean wrecked = payload.wrecked();
            float pitch = payload.dentPitch();
            float roll = payload.dentRoll();
            boolean pulse = payload.impactPulse();
            ctx.client().execute(() -> {
                long prevTime = STATES.getOrDefault(carId, ClientDamageState.CLEAN).lastImpactTimeMs();
                long impactTime = pulse ? System.currentTimeMillis() : prevTime;
                if (hits <= 0 && !wrecked && !pulse) {
                    STATES.remove(carId);
                } else {
                    STATES.put(carId, new ClientDamageState(hits, wrecked, pitch, roll, impactTime));
                }
            });
        });
    }

    public static ClientDamageState getState(int carId) {
        return STATES.getOrDefault(carId, ClientDamageState.CLEAN);
    }
}
