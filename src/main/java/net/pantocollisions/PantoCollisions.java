package net.pantocollisions;

import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.networking.v1.EntityTrackingEvents;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.PlayerLookup;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.entity.Entity;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.damage.DamageSource;
import net.minecraft.entity.mob.CreeperEntity;
import net.minecraft.entity.mob.SlimeEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.particle.ParticleTypes;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.World;
import pico.Drive;
import pico.Pico;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

public final class PantoCollisions implements ModInitializer {
    public static final String MOD_ID = "panto_collisions";

    // Анти-спам кулдаун повторного урона по конкретному мобу/игроку от конкретной машины
    private static final Map<Pico, Map<Integer, Long>> HIT_COOLDOWNS = new WeakHashMap<>();

    public record SyncDamagePayload(
            int carId,
            int damageHits,
            boolean wrecked,
            float dentPitch,
            float dentRoll,
            boolean impactPulse
    ) implements CustomPayload {
        public static final Id<SyncDamagePayload> ID =
                new Id<>(Identifier.of(MOD_ID, "sync_damage"));

        public static final PacketCodec<RegistryByteBuf, SyncDamagePayload> CODEC =
                PacketCodec.ofStatic(
                        (buf, p) -> {
                            buf.writeVarInt(p.carId());
                            buf.writeVarInt(p.damageHits());
                            buf.writeBoolean(p.wrecked());
                            buf.writeFloat(p.dentPitch());
                            buf.writeFloat(p.dentRoll());
                            buf.writeBoolean(p.impactPulse());
                        },
                        buf -> new SyncDamagePayload(
                                buf.readVarInt(),
                                buf.readVarInt(),
                                buf.readBoolean(),
                                buf.readFloat(),
                                buf.readFloat(),
                                buf.readBoolean()
                        )
                );

        @Override
        public Id<? extends CustomPayload> getId() {
            return ID;
        }
    }

    @Override
    public void onInitialize() {
        PayloadTypeRegistry.playS2C().register(SyncDamagePayload.ID, SyncDamagePayload.CODEC);

        // При входе игрока в зону видимости машины сразу отправляем её состояние повреждений/поломки
        EntityTrackingEvents.START_TRACKING.register((entity, player) -> {
            if (entity instanceof Pico car && entity instanceof DamageHolder holder) {
                if (holder.pantoCollisions$getDamageHits() > 0 || holder.pantoCollisions$isWrecked()) {
                    ServerPlayNetworking.send(player, createPayload(car, holder, false));
                }
            }
        });
    }

    public static SyncDamagePayload createPayload(Pico car, DamageHolder holder, boolean impactPulse) {
        return new SyncDamagePayload(
                car.getId(),
                holder.pantoCollisions$getDamageHits(),
                holder.pantoCollisions$isWrecked(),
                holder.pantoCollisions$getDentPitch(),
                holder.pantoCollisions$getDentRoll(),
                impactPulse
        );
    }

    public static void broadcastState(Pico car, DamageHolder holder, boolean impactPulse) {
        if (!(car.getWorld() instanceof ServerWorld)) return;
        SyncDamagePayload payload = createPayload(car, holder, impactPulse);
        for (ServerPlayerEntity tracker : PlayerLookup.tracking(car)) {
            ServerPlayNetworking.send(tracker, payload);
        }
    }

    /**
     * Полностью останавливает и глушит сгоревшую машину.
     */
    public static void freezeWreckedCar(Pico car, DamageHolder holder) {
        Drive drive = holder.pantoCollisions$getDrive();
        drive.speed = 0.0;
        drive.dx = 0.0;
        drive.dz = 0.0;
        drive.boosting = false;
        drive.drifting = false;
        drive.burnout = false;
        if (((Object) drive) instanceof DriveAccess access) {
            access.pantoCollisions$setLateral(0.0);
            access.pantoCollisions$setSpin(0.0);
        }
        holder.pantoCollisions$clearInputs();
        car.setVelocity(0.0, Math.min(car.getVelocity().y, 0.0), 0.0);
    }

    /**
     * Серверный обработчик эффектов сгоревшего остова (дым и искры).
     */
    public static void tickWreckedEffects(Pico car, ServerWorld world) {
        if (car.age % 4 == 0) {
            world.spawnParticles(
                    ParticleTypes.LARGE_SMOKE,
                    car.getX() + (world.random.nextDouble() - 0.5) * 0.9,
                    car.getY() + 0.85,
                    car.getZ() + (world.random.nextDouble() - 0.5) * 0.9,
                    1, 0.08, 0.06, 0.08, 0.015
            );
        }
        if (car.age % 12 == 0) {
            world.spawnParticles(
                    ParticleTypes.FLAME,
                    car.getX() + (world.random.nextDouble() - 0.5) * 0.5,
                    car.getY() + 0.65,
                    car.getZ() + (world.random.nextDouble() - 0.5) * 0.5,
                    1, 0.05, 0.04, 0.05, 0.01
            );
        }
    }

    /**
     * Добавляет машине вмятину (визуальную деформацию). При достижении лимита — взрыв и поломка.
     */
    public static void applyCarDamage(Pico car, DamageHolder holder, ServerWorld world, int hitsToAdd, double hitFromX, double hitFromZ) {
        if (holder.pantoCollisions$isWrecked() || hitsToAdd <= 0) return;
        if (holder.pantoCollisions$getDentCooldown() > 0 && hitsToAdd == 1) return;

        int newHits = Math.min(CollisionConfig.MAX_DAMAGE_HITS, holder.pantoCollisions$getDamageHits() + hitsToAdd);
        holder.pantoCollisions$setDamageHits(newHits);
        holder.pantoCollisions$setDentCooldown(CollisionConfig.CAR_DENT_COOLDOWN_TICKS);

        // Вычисляем направление удара в локальных координатах машины для перекоса кузова
        double rad = Math.toRadians(car.getYaw());
        double rx = hitFromX - car.getX();
        double rz = hitFromZ - car.getZ();
        double localForward = rz * Math.cos(rad) - rx * Math.sin(rad);
        double localRight = rx * Math.cos(rad) + rz * Math.sin(rad);

        float pitch = MathHelper.clamp(
                holder.pantoCollisions$getDentPitch() + (float) (localForward >= 0 ? -0.9 : 0.9) + (world.random.nextFloat() - 0.5f) * 0.6f,
                -7.5f, 7.5f
        );
        float roll = MathHelper.clamp(
                holder.pantoCollisions$getDentRoll() + (float) (localRight >= 0 ? 1.1 : -1.1) + (world.random.nextFloat() - 0.5f) * 0.7f,
                -9.0f, 9.0f
        );
        holder.pantoCollisions$setDentPitch(pitch);
        holder.pantoCollisions$setDentRoll(roll);

        world.playSound(null, car.getX(), car.getY(), car.getZ(),
                SoundEvents.ENTITY_ZOMBIE_ATTACK_IRON_DOOR, SoundCategory.NEUTRAL,
                0.7f, 0.75f + world.random.nextFloat() * 0.35f);
        world.spawnParticles(ParticleTypes.CRIT,
                car.getX(), car.getY() + 0.65, car.getZ(),
                6, 0.45, 0.25, 0.45, 0.08);

        if (newHits >= CollisionConfig.MAX_DAMAGE_HITS) {
            explodeAndWreck(car, holder, world, false, CollisionConfig.WRECK_EXPLOSION_POWER);
        } else {
            broadcastState(car, holder, true);
        }
    }

    private static void explodeAndWreck(Pico car, DamageHolder holder, ServerWorld world, boolean killPassengers, float explosionPower) {
        List<Entity> passengers = new ArrayList<>(car.getPassengerList());
        holder.pantoCollisions$setDamageHits(CollisionConfig.MAX_DAMAGE_HITS);
        holder.pantoCollisions$setWrecked(true);
        car.removeAllPassengers();
        freezeWreckedCar(car, holder);
        holder.pantoCollisions$syncMotionTrackers();

        world.createExplosion(
                car,
                car.getX(),
                car.getY() + 0.55,
                car.getZ(),
                explosionPower,
                World.ExplosionSourceType.MOB
        );

        if (killPassengers) {
            DamageSource explosionSource = world.getDamageSources().explosion(car, null);
            for (Entity passenger : passengers) {
                if (passenger instanceof LivingEntity living && living.isAlive()) {
                    float lethal = Math.max(1000.0f, living.getMaxHealth() * 10.0f);
                    living.damage(explosionSource, lethal);
                }
            }
        }

        world.spawnParticles(ParticleTypes.CAMPFIRE_COSY_SMOKE,
                car.getX(), car.getY() + 0.9, car.getZ(),
                18, 0.6, 0.4, 0.6, 0.05);

        broadcastState(car, holder, true);
    }

    /**
     * Получает горизонтальную скорость машины (блоки/тик).
     */
    public static double getWorldVx(Pico car, Drive drive) {
        double rad = Math.toRadians(car.getYaw());
        double lat = (((Object) drive) instanceof DriveAccess a) ? a.pantoCollisions$getLateral() : 0.0;
        return -Math.sin(rad) * drive.speed + Math.cos(rad) * lat;
    }

    public static double getWorldVz(Pico car, Drive drive) {
        double rad = Math.toRadians(car.getYaw());
        double lat = (((Object) drive) instanceof DriveAccess a) ? a.pantoCollisions$getLateral() : 0.0;
        return Math.cos(rad) * drive.speed + Math.sin(rad) * lat;
    }

    public static void setWorldVelocity(Pico car, Drive drive, double vx, double vz) {
        double rad = Math.toRadians(car.getYaw());
        double cos = Math.cos(rad);
        double sin = Math.sin(rad);
        drive.speed = vz * cos - vx * sin;
        if (((Object) drive) instanceof DriveAccess access) {
            access.pantoCollisions$setLateral(vx * cos + vz * sin);
        }
        drive.dx = vx;
        drive.dz = vz;
    }

    /**
     * Обработка столкновений машины с мобами и игроками (блокировка прохода, урон, инстакилл, крипер, слайм).
     */
    public static void handleLivingCollisions(Pico car, DamageHolder holder, ServerWorld world, double preSpeed) {
        Drive drive = holder.pantoCollisions$getDrive();
        double vx = getWorldVx(car, drive);
        double vz = getWorldVz(car, drive);
        double speed = Math.max(preSpeed, Math.hypot(vx, vz));

        Box queryBox = car.getBoundingBox().expand(
                CollisionConfig.MOB_BOX_EXPAND_XZ,
                CollisionConfig.MOB_BOX_EXPAND_Y,
                CollisionConfig.MOB_BOX_EXPAND_XZ
        );

        List<LivingEntity> targets = world.getEntitiesByClass(
                LivingEntity.class,
                queryBox,
                e -> e.isAlive() && !e.isSpectator() && !car.hasPassenger(e) && e.getVehicle() != car
        );
        if (targets.isEmpty()) return;

        long now = world.getTime();
        Map<Integer, Long> cooldowns = HIT_COOLDOWNS.computeIfAbsent(car, k -> new WeakHashMap<>());
        // Небольшая очистка устаревших записей при росте мапы
        if (cooldowns.size() > 64) {
            cooldowns.entrySet().removeIf(entry -> now - entry.getValue() > 40L);
        }

        for (LivingEntity target : targets) {
            double dx = target.getX() - car.getX();
            double dz = target.getZ() - car.getZ();
            double dist = Math.hypot(dx, dz);
            double nx = dist > 1e-4 ? dx / dist : -Math.sin(Math.toRadians(car.getYaw()));
            double nz = dist > 1e-4 ? dz / dist : Math.cos(Math.toRadians(car.getYaw()));

            // 1. Особый случай: крипер сразу взрывает машину и убивает всех внутри неё
            if (target instanceof CreeperEntity creeper) {
                float power = creeper.shouldRenderOverlay()
                        ? CollisionConfig.CHARGED_CREEPER_EXPLOSION_POWER
                        : CollisionConfig.CREEPER_EXPLOSION_POWER;
                creeper.discard();
                explodeAndWreck(
                        car,
                        holder,
                        world,
                        true,
                        Math.max(CollisionConfig.WRECK_EXPLOSION_POWER, power)
                );
                return;
            }

            // 2. Особый случай: слайм немного отталкивает/откидывает машину назад
            if (target instanceof SlimeEntity slime) {
                double sizeBoost = Math.min(0.18, slime.getSize() * 0.04);
                double bounce = Math.max(
                        CollisionConfig.SLIME_MIN_BOUNCE_SPEED,
                        speed * CollisionConfig.SLIME_BOUNCE_MULTIPLIER + sizeBoost
                );
                setWorldVelocity(car, drive, -nx * bounce, -nz * bounce);
                car.setVelocity(car.getVelocity().x, Math.max(car.getVelocity().y, CollisionConfig.SLIME_BOUNCE_UP), car.getVelocity().z);
                car.velocityModified = true;
                holder.pantoCollisions$syncMotionTrackers();

                // Отталкиваем и самого слайма чуть в сторону
                target.setVelocity(nx * (0.28 + speed * 0.4), 0.22, nz * (0.28 + speed * 0.4));
                target.velocityModified = true;

                world.playSound(null, car.getX(), car.getY(), car.getZ(),
                        SoundEvents.ENTITY_SLIME_SQUISH, SoundCategory.NEUTRAL, 1.0f, 0.9f);
                world.spawnParticles(ParticleTypes.ITEM_SLIME,
                        target.getX(), target.getY() + 0.4, target.getZ(),
                        10, 0.3, 0.2, 0.3, 0.05);
                continue;
            }

            // 3. Коллизия: машина НЕ должна проезжать сквозь моба или игрока
            double targetRadius = target.getWidth() * 0.5;
            double carRadius = car.getWidth() * 0.5 + 0.22;
            double minSep = targetRadius + carRadius;
            if (dist < minSep) {
                double pushDist = (minSep - dist) + 0.08;
                double newX = target.getX() + nx * pushDist;
                double newZ = target.getZ() + nz * pushDist;
                target.requestTeleport(newX, target.getY(), newZ);
            }

            // Небольшой физический отклик самой машины, чтобы она «упиралась» в мобов
            if (speed < CollisionConfig.MIN_DAMAGE_SPEED) {
                setWorldVelocity(car, drive, vx * 0.45, vz * 0.45);
                holder.pantoCollisions$syncMotionTrackers();
            }

            // 4. Урон и откидывание на высокой скорости (для мобов и игроков)
            if (speed >= CollisionConfig.MIN_DAMAGE_SPEED) {
                Long lastHit = cooldowns.get(target.getId());
                if (lastHit != null && now - lastHit < CollisionConfig.ENTITY_HIT_COOLDOWN_TICKS) {
                    continue;
                }
                cooldowns.put(target.getId(), now);

                boolean instaKill = speed >= CollisionConfig.INSTAKILL_SPEED;
                float damage = instaKill
                        ? Math.max(1000.0f, target.getMaxHealth() * 10.0f)
                        : CollisionConfig.BASE_DAMAGE + (float) ((speed - CollisionConfig.MIN_DAMAGE_SPEED) * CollisionConfig.DAMAGE_PER_SPEED);

                DamageSource source = (car.getControllingPassenger() instanceof PlayerEntity driver)
                        ? world.getDamageSources().playerAttack(driver)
                        : world.getDamageSources().generic();

                target.damage(source, damage);

                double knock = Math.min(1.4, 0.35 + speed * 1.15);
                Vec3d dir = (speed > 0.05 && Math.hypot(vx, vz) > 0.05)
                        ? new Vec3d(vx, 0.0, vz).normalize()
                        : new Vec3d(nx, 0.0, nz);
                target.setVelocity(
                        target.getVelocity().x * 0.25 + dir.x * knock,
                        Math.max(target.getVelocity().y, instaKill ? 0.55 : 0.28 + speed * 0.3),
                        target.getVelocity().z * 0.25 + dir.z * knock
                );
                target.velocityModified = true;

                // Смятие и небольшое торможение машины от удара
                double slowFactor = instaKill ? 0.88 : 0.72;
                setWorldVelocity(car, drive, vx * slowFactor, vz * slowFactor);
                holder.pantoCollisions$syncMotionTrackers();

                world.playSound(null, target.getX(), target.getY(), target.getZ(),
                        SoundEvents.ENTITY_PLAYER_ATTACK_KNOCKBACK, SoundCategory.PLAYERS,
                        0.9f, instaKill ? 0.7f : 1.0f);

                applyCarDamage(car, holder, world, 1, target.getX(), target.getZ());
            }
        }
    }

    /**
     * Столкновение 1-й машины со 2-й в духе GTA Online «Смартики»:
     * вторую машину ощутимо откидывает в направлении удара, чуть подкидывает и закручивает.
     */
    public static void handleCarCollisions(Pico car, DamageHolder holder, ServerWorld world) {
        if (holder.pantoCollisions$getBumpCooldown() > 0) return;

        Box box = car.getBoundingBox().expand(0.32, 0.25, 0.32);
        List<Pico> others = world.getEntitiesByClass(Pico.class, box, other -> other != car && other.isAlive());
        if (others.isEmpty()) return;

        Drive d1 = holder.pantoCollisions$getDrive();
        double vx1 = getWorldVx(car, d1);
        double vz1 = getWorldVz(car, d1);

        for (Pico other : others) {
            if (!(other instanceof DamageHolder otherHolder)) continue;
            if (otherHolder.pantoCollisions$getBumpCooldown() > 0) continue;

            Drive d2 = otherHolder.pantoCollisions$getDrive();
            double vx2 = getWorldVx(other, d2);
            double vz2 = getWorldVz(other, d2);

            double dx = other.getX() - car.getX();
            double dz = other.getZ() - car.getZ();
            double dist = Math.hypot(dx, dz);
            if (dist < 1e-4) continue;

            double nx = dx / dist;
            double nz = dz / dist;

            double relSpeed = (vx1 - vx2) * nx + (vz1 - vz2) * nz;
            if (relSpeed < CollisionConfig.CAR_BUMP_MIN_REL_SPEED) continue;

            // Если вторая машина уже сгорела, она работает как тяжелый остов (не улетает далеко)
            double knockScale = otherHolder.pantoCollisions$isWrecked() ? 0.15 : CollisionConfig.CAR_BUMP_KNOCKBACK;
            double impulse = Math.min(CollisionConfig.CAR_BUMP_MAX_IMPULSE, relSpeed * knockScale);

            if (!otherHolder.pantoCollisions$isWrecked()) {
                setWorldVelocity(other, d2, vx2 + nx * impulse, vz2 + nz * impulse);
                if (((Object) d2) instanceof DriveAccess a2) {
                    double spinKick = ((world.random.nextBoolean() ? 1.0 : -1.0) * Math.min(0.18, impulse * 0.28));
                    a2.pantoCollisions$setSpin(MathHelper.clamp(a2.pantoCollisions$getSpin() + spinKick, -0.24, 0.24));
                }
                if (relSpeed >= 0.22) {
                    other.setVelocity(other.getVelocity().x, Math.max(other.getVelocity().y, CollisionConfig.CAR_BUMP_POP_UP), other.getVelocity().z);
                    other.velocityModified = true;
                }
                otherHolder.pantoCollisions$syncMotionTrackers();
            }

            // Первая машина слегка замедляется от передачи импульса
            if (!holder.pantoCollisions$isWrecked()) {
                double recoil = otherHolder.pantoCollisions$isWrecked() ? impulse * 0.65 : impulse * 0.30;
                setWorldVelocity(car, d1, vx1 - nx * recoil, vz1 - nz * recoil);
                holder.pantoCollisions$syncMotionTrackers();
            }

            holder.pantoCollisions$setBumpCooldown(CollisionConfig.CAR_BUMP_COOLDOWN_TICKS);
            otherHolder.pantoCollisions$setBumpCooldown(CollisionConfig.CAR_BUMP_COOLDOWN_TICKS);

            if (relSpeed >= CollisionConfig.CAR_DENT_MIN_REL_SPEED) {
                applyCarDamage(car, holder, world, 1, other.getX(), other.getZ());
                applyCarDamage(other, otherHolder, world, 1, car.getX(), car.getZ());
            } else {
                world.playSound(null, (car.getX() + other.getX()) * 0.5, car.getY() + 0.5, (car.getZ() + other.getZ()) * 0.5,
                        SoundEvents.BLOCK_ANVIL_LAND, SoundCategory.NEUTRAL, 0.25f, 1.4f);
            }
        }
    }
}
