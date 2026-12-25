package net.pantocollisions;

import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.networking.v1.EntityTrackingEvents;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.PlayerLookup;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.entity.Entity;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.damage.DamageSource;
import net.minecraft.entity.mob.CreeperEntity;
import net.minecraft.entity.mob.MobEntity;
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
            List<Dent> dents,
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
                            List<Dent> list = p.dents() == null ? List.of() : p.dents();
                            int count = Math.min(Dent.MAX_DENTS, list.size());
                            buf.writeVarInt(count);
                            for (int i = 0; i < count; i++) {
                                Dent d = list.get(i);
                                buf.writeFloat(d.localX());
                                buf.writeFloat(d.localY());
                                buf.writeFloat(d.localZ());
                                buf.writeFloat(d.dirX());
                                buf.writeFloat(d.dirY());
                                buf.writeFloat(d.dirZ());
                                buf.writeFloat(d.strength());
                                buf.writeFloat(d.radius());
                            }
                            buf.writeBoolean(p.impactPulse());
                        },
                        buf -> {
                            int carId = buf.readVarInt();
                            int hits = buf.readVarInt();
                            boolean wrecked = buf.readBoolean();
                            float pitch = buf.readFloat();
                            float roll = buf.readFloat();
                            int count = Math.max(0, Math.min(Dent.MAX_DENTS, buf.readVarInt()));
                            List<Dent> dents = new ArrayList<>(count);
                            for (int i = 0; i < count; i++) {
                                dents.add(new Dent(
                                        buf.readFloat(),
                                        buf.readFloat(),
                                        buf.readFloat(),
                                        buf.readFloat(),
                                        buf.readFloat(),
                                        buf.readFloat(),
                                        buf.readFloat(),
                                        buf.readFloat()
                                ));
                            }
                            boolean pulse = buf.readBoolean();
                            return new SyncDamagePayload(carId, hits, wrecked, pitch, roll, dents, pulse);
                        }
                );

        @Override
        public Id<? extends CustomPayload> getId() {
            return ID;
        }
    }

    @Override
    public void onInitialize() {
        PayloadTypeRegistry.playS2C().register(SyncDamagePayload.ID, SyncDamagePayload.CODEC);

        // При входе игрока в зону видимости машины сразу отправляем её состояние и все локальные вмятины
        EntityTrackingEvents.START_TRACKING.register((entity, player) -> {
            if (entity instanceof Pico car && entity instanceof DamageHolder holder) {
                if (holder.pantoCollisions$getDamageHits() > 0
                        || holder.pantoCollisions$isWrecked()
                        || !holder.pantoCollisions$getDents().isEmpty()) {
                    ServerPlayNetworking.send(player, createPayload(car, holder, false));
                }
            }
        });

        // Игрок внутри машины не получает урон от мобов (кроме криперов). Другие игроки всё ещё могут бить.
        ServerLivingEntityEvents.ALLOW_DAMAGE.register((entity, source, amount) -> {
            if (entity instanceof PlayerEntity player && player.getVehicle() instanceof Pico) {
                Entity attacker = source.getAttacker();
                if (attacker instanceof MobEntity && !(attacker instanceof CreeperEntity)) {
                    return false;
                }
            }
            return true;
        });
    }

    public static SyncDamagePayload createPayload(Pico car, DamageHolder holder, boolean impactPulse) {
        return new SyncDamagePayload(
                car.getId(),
                holder.pantoCollisions$getDamageHits(),
                holder.pantoCollisions$isWrecked(),
                holder.pantoCollisions$getDentPitch(),
                holder.pantoCollisions$getDentRoll(),
                List.copyOf(holder.pantoCollisions$getDents()),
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
     * Серверный обработчик эффектов сгоревшего остова (густой чёрный дым и огонь).
     */
    public static void tickWreckedEffects(Pico car, ServerWorld world) {
        if (car.age % 3 == 0) {
            world.spawnParticles(
                    ParticleTypes.LARGE_SMOKE,
                    car.getX() + (world.random.nextDouble() - 0.5) * 1.0,
                    car.getY() + 0.75,
                    car.getZ() + (world.random.nextDouble() - 0.5) * 1.0,
                    2, 0.12, 0.08, 0.12, 0.02
            );
        }
        if (car.age % 9 == 0) {
            world.spawnParticles(
                    ParticleTypes.FLAME,
                    car.getX() + (world.random.nextDouble() - 0.5) * 0.65,
                    car.getY() + 0.55,
                    car.getZ() + (world.random.nextDouble() - 0.5) * 0.65,
                    1, 0.08, 0.05, 0.08, 0.015
            );
        }
    }

    /**
     * Вычисляет локальную точку удара на поверхности кузова (+Z перед, -Z зад, +X право, -X лево)
     * и силу вмятины от скорости столкновения.
     */
    public static Dent computeLocalDent(Pico car, double hitWorldX, double hitWorldZ, double impactSpeed) {
        double rad = Math.toRadians(car.getYaw());
        double cos = Math.cos(rad);
        double sin = Math.sin(rad);
        double rx = hitWorldX - car.getX();
        double rz = hitWorldZ - car.getZ();

        // Точное соответствие матрице pico/Client$Render: rotY(-yaw) -> local (+Z = forward, +X = right)
        float lx = (float) (rx * cos + rz * sin);
        float lz = (float) (rz * cos - rx * sin);

        // Проецируем точку контакта на внешний контур кузова Panto (ширина ~1.7, длина ~2.5)
        float halfW = 0.85f;
        float halfL = 1.25f;
        float mag = (float) Math.hypot(lx, lz);
        if (mag > 1e-4f) {
            float sx = halfW / Math.max(0.01f, Math.abs(lx));
            float sz = halfL / Math.max(0.01f, Math.abs(lz));
            float k = Math.min(sx, sz);
            lx = MathHelper.clamp(lx * k, -halfW, halfW);
            lz = MathHelper.clamp(lz * k, -halfL, halfL);
        } else {
            lx = 0.0f;
            lz = halfL;
        }

        // Направление вдавливания строго внутрь кузова
        float dLen = (float) Math.hypot(lx, lz);
        float dirX = dLen > 1e-4f ? -lx / dLen : 0.0f;
        float dirZ = dLen > 1e-4f ? -lz / dLen : -1.0f;

        // Медленный удар (~0.15) -> аккуратная вмятина (~0.18); быстрый (~0.75+) -> гармошка (1.0)
        float strength = MathHelper.clamp((float) ((impactSpeed - 0.08) / 0.62), 0.14f, 1.0f);
        float radius = 0.72f + strength * 0.62f;

        return new Dent(lx, 0.62f, lz, dirX, 0.0f, dirZ, strength, radius);
    }

    /**
     * Добавляет машине локальную вмятину в точке удара. При достижении лимита — взрыв и поломка.
     */
    public static void applyCarDamage(
            Pico car,
            DamageHolder holder,
            ServerWorld world,
            int hitsToAdd,
            double hitFromX,
            double hitFromZ,
            double impactSpeed
    ) {
        if (holder.pantoCollisions$isWrecked() || hitsToAdd <= 0) return;
        if (holder.pantoCollisions$getDentCooldown() > 0 && hitsToAdd == 1) return;

        Dent dent = computeLocalDent(car, hitFromX, hitFromZ, impactSpeed);
        holder.pantoCollisions$addDent(dent);

        int newHits = Math.min(CollisionConfig.MAX_DAMAGE_HITS, holder.pantoCollisions$getDamageHits() + hitsToAdd);
        holder.pantoCollisions$setDamageHits(newHits);
        holder.pantoCollisions$setDentCooldown(CollisionConfig.CAR_DENT_COOLDOWN_TICKS);

        // Лёгкий дополнительный перекос подвески в сторону удара (усиливается с ростом скорости)
        float tiltScale = 0.7f + dent.strength() * 1.4f;
        float pitch = MathHelper.clamp(
                holder.pantoCollisions$getDentPitch() + dent.dirZ() * tiltScale,
                -8.5f, 8.5f
        );
        float roll = MathHelper.clamp(
                holder.pantoCollisions$getDentRoll() - dent.dirX() * tiltScale,
                -10.0f, 10.0f
        );
        holder.pantoCollisions$setDentPitch(pitch);
        holder.pantoCollisions$setDentRoll(roll);

        world.playSound(null, car.getX(), car.getY(), car.getZ(),
                SoundEvents.ENTITY_ZOMBIE_ATTACK_IRON_DOOR, SoundCategory.NEUTRAL,
                0.85f, 0.68f + world.random.nextFloat() * 0.35f);
        world.spawnParticles(ParticleTypes.CRIT,
                hitFromX, car.getY() + 0.65, hitFromZ,
                Math.max(4, Math.round(6 + dent.strength() * 8)), 0.35, 0.25, 0.35, 0.09);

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

        // При взрыве добавляем сильные вмятины спереди и по углам, чтобы сгоревший остов был сильно покорёжен
        if (holder.pantoCollisions$getDents().size() < 3) {
            holder.pantoCollisions$addDent(new Dent(0.0f, 0.65f, 1.25f, 0.0f, 0.0f, -1.0f, 0.95f, 1.30f));
            holder.pantoCollisions$addDent(new Dent(0.85f, 0.60f, 0.35f, -0.92f, 0.0f, -0.38f, 0.78f, 1.15f));
            holder.pantoCollisions$addDent(new Dent(-0.85f, 0.60f, -0.45f, 0.90f, 0.0f, 0.42f, 0.75f, 1.15f));
        }

        if (Math.abs(holder.pantoCollisions$getDentRoll()) < 6.5f) {
            holder.pantoCollisions$setDentRoll(world.random.nextBoolean() ? 8.5f : -8.5f);
        }
        if (Math.abs(holder.pantoCollisions$getDentPitch()) < 4.5f) {
            holder.pantoCollisions$setDentPitch(world.random.nextBoolean() ? 6.0f : -6.0f);
        }

        car.removeAllPassengers();
        freezeWreckedCar(car, holder);
        holder.pantoCollisions$syncMotionTrackers();

        double x = car.getX();
        double y = car.getY();
        double z = car.getZ();

        world.createExplosion(
                car,
                x,
                y + 0.55,
                z,
                explosionPower,
                World.ExplosionSourceType.MOB
        );

        // Гарантированные визуальные эффекты взрыва на всех клиентах
        world.spawnParticles(ParticleTypes.EXPLOSION_EMITTER, x, y + 0.7, z, 2, 0.3, 0.2, 0.3, 0.0);
        world.spawnParticles(ParticleTypes.EXPLOSION, x, y + 0.6, z, 10, 0.85, 0.5, 0.85, 0.05);
        world.spawnParticles(ParticleTypes.FLAME, x, y + 0.7, z, 24, 0.75, 0.45, 0.75, 0.12);
        world.spawnParticles(ParticleTypes.LARGE_SMOKE, x, y + 0.8, z, 28, 0.8, 0.5, 0.8, 0.08);
        world.spawnParticles(ParticleTypes.CAMPFIRE_COSY_SMOKE, x, y + 0.9, z, 16, 0.6, 0.4, 0.6, 0.05);

        if (killPassengers) {
            DamageSource explosionSource = world.getDamageSources().explosion(car, null);
            for (Entity passenger : passengers) {
                if (passenger instanceof LivingEntity living && living.isAlive()) {
                    float lethal = Math.max(1000.0f, living.getMaxHealth() * 10.0f);
                    living.damage(explosionSource, lethal);
                }
            }
        }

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
     * Мобы и игроки НЕ замедляют машину (кроме отскока от слайма/магмакуба и взрыва крипера).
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
                holder.pantoCollisions$addDent(computeLocalDent(car, creeper.getX(), creeper.getZ(), Math.max(0.8, speed)));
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

            // 2. Особый случай: слайм/магмакуб немного отталкивает/откидывает машину назад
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

                target.setVelocity(nx * (0.28 + speed * 0.4), 0.22, nz * (0.28 + speed * 0.4));
                target.velocityModified = true;

                world.playSound(null, car.getX(), car.getY(), car.getZ(),
                        SoundEvents.ENTITY_SLIME_SQUISH, SoundCategory.NEUTRAL, 1.0f, 0.9f);
                world.spawnParticles(ParticleTypes.ITEM_SLIME,
                        target.getX(), target.getY() + 0.4, target.getZ(),
                        10, 0.3, 0.2, 0.3, 0.05);
                continue;
            }

            // 3. Коллизия: машина НЕ проходит сквозь моба или игрока (без потери скорости машины)
            double targetRadius = target.getWidth() * 0.5;
            double carRadius = car.getWidth() * 0.5 + 0.22;
            double minSep = targetRadius + carRadius;
            if (dist < minSep) {
                double pushDist = (minSep - dist) + 0.12;
                double newX = target.getX() + nx * pushDist;
                double newZ = target.getZ() + nz * pushDist;
                target.requestTeleport(newX, target.getY(), newZ);
            }

            // 4. Урон и откидывание на высокой скорости — скорость машины НЕ сбрасывается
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

                world.playSound(null, target.getX(), target.getY(), target.getZ(),
                        SoundEvents.ENTITY_PLAYER_ATTACK_KNOCKBACK, SoundCategory.PLAYERS,
                        0.9f, instaKill ? 0.7f : 1.0f);

                applyCarDamage(car, holder, world, 1, target.getX(), target.getZ(), speed);
            }
        }
    }

    /**
     * Столкновение 1-й машины со 2-й в духе GTA Online «Смартики»:
     * вторую машину ощутимо откидывает, закручивает и обе получают локальную вмятину в точке контакта.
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

            if (!holder.pantoCollisions$isWrecked()) {
                double recoil = otherHolder.pantoCollisions$isWrecked() ? impulse * 0.65 : impulse * 0.30;
                setWorldVelocity(car, d1, vx1 - nx * recoil, vz1 - nz * recoil);
                holder.pantoCollisions$syncMotionTrackers();
            }

            holder.pantoCollisions$setBumpCooldown(CollisionConfig.CAR_BUMP_COOLDOWN_TICKS);
            otherHolder.pantoCollisions$setBumpCooldown(CollisionConfig.CAR_BUMP_COOLDOWN_TICKS);

            if (relSpeed >= CollisionConfig.CAR_DENT_MIN_REL_SPEED) {
                applyCarDamage(car, holder, world, 1, other.getX(), other.getZ(), relSpeed);
                applyCarDamage(other, otherHolder, world, 1, car.getX(), car.getZ(), relSpeed);
            } else {
                world.playSound(null, (car.getX() + other.getX()) * 0.5, car.getY() + 0.5, (car.getZ() + other.getZ()) * 0.5,
                        SoundEvents.BLOCK_ANVIL_LAND, SoundCategory.NEUTRAL, 0.25f, 1.4f);
            }
        }
    }
}
