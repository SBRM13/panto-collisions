package net.pantocollisions.mixin;

import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityType;
import net.minecraft.entity.data.TrackedData;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.nbt.NbtElement;
import net.minecraft.nbt.NbtList;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.text.Text;
import net.minecraft.util.ActionResult;
import net.minecraft.util.Hand;
import net.minecraft.world.World;
import net.pantocollisions.CollisionConfig;
import net.pantocollisions.DamageHolder;
import net.pantocollisions.Dent;
import net.pantocollisions.PantoCollisions;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import pico.Drive;
import pico.Pico;

import java.util.ArrayList;
import java.util.List;

@Mixin(Pico.class)
public abstract class PicoMixin extends Entity implements DamageHolder {
    @Shadow(remap = false)
    static TrackedData<Float> HEADING;

    @Shadow(remap = false)
    static TrackedData<Integer> KPH;

    @Shadow(remap = false)
    Drive drive;

    @Shadow(remap = false)
    int keys;

    @Shadow(remap = false)
    boolean boostRequested;

    @Unique
    private int pantoCollisions$damageHits = 0;

    @Unique
    private boolean pantoCollisions$wrecked = false;

    @Unique
    private float pantoCollisions$dentPitch = 0f;

    @Unique
    private float pantoCollisions$dentRoll = 0f;

    @Unique
    private final List<Dent> pantoCollisions$dents = new ArrayList<>();

    @Unique
    private int pantoCollisions$dentCooldown = 0;

    @Unique
    private int pantoCollisions$bumpCooldown = 0;

    @Unique
    private double pantoCollisions$preTickSpeed = 0.0;

    @Unique
    private double pantoCollisions$preTickVx = 0.0;

    @Unique
    private double pantoCollisions$preTickVz = 0.0;

    protected PicoMixin(EntityType<?> type, World world) {
        super(type, world);
    }

    @Override
    public int pantoCollisions$getDamageHits() {
        return this.pantoCollisions$damageHits;
    }

    @Override
    public void pantoCollisions$setDamageHits(int hits) {
        this.pantoCollisions$damageHits = hits;
    }

    @Override
    public boolean pantoCollisions$isWrecked() {
        return this.pantoCollisions$wrecked;
    }

    @Override
    public void pantoCollisions$setWrecked(boolean wrecked) {
        this.pantoCollisions$wrecked = wrecked;
    }

    @Override
    public float pantoCollisions$getDentPitch() {
        return this.pantoCollisions$dentPitch;
    }

    @Override
    public void pantoCollisions$setDentPitch(float pitch) {
        this.pantoCollisions$dentPitch = pitch;
    }

    @Override
    public float pantoCollisions$getDentRoll() {
        return this.pantoCollisions$dentRoll;
    }

    @Override
    public void pantoCollisions$setDentRoll(float roll) {
        this.pantoCollisions$dentRoll = roll;
    }

    @Override
    public List<Dent> pantoCollisions$getDents() {
        return this.pantoCollisions$dents;
    }

    @Override
    public void pantoCollisions$addDent(Dent dent) {
        if (this.pantoCollisions$dents.size() >= Dent.MAX_DENTS) {
            this.pantoCollisions$dents.remove(0);
        }
        this.pantoCollisions$dents.add(dent);
    }

    @Override
    public void pantoCollisions$setDents(List<Dent> dents) {
        this.pantoCollisions$dents.clear();
        if (dents == null) return;
        int start = Math.max(0, dents.size() - Dent.MAX_DENTS);
        for (int i = start; i < dents.size(); i++) {
            this.pantoCollisions$dents.add(dents.get(i));
        }
    }

    @Override
    public int pantoCollisions$getDentCooldown() {
        return this.pantoCollisions$dentCooldown;
    }

    @Override
    public void pantoCollisions$setDentCooldown(int ticks) {
        this.pantoCollisions$dentCooldown = ticks;
    }

    @Override
    public int pantoCollisions$getBumpCooldown() {
        return this.pantoCollisions$bumpCooldown;
    }

    @Override
    public void pantoCollisions$setBumpCooldown(int ticks) {
        this.pantoCollisions$bumpCooldown = ticks;
    }

    @Override
    public Drive pantoCollisions$getDrive() {
        return this.drive;
    }

    @Override
    public void pantoCollisions$clearInputs() {
        this.keys = 0;
        this.boostRequested = false;
    }

    @Override
    public void pantoCollisions$syncMotionTrackers() {
        Pico self = (Pico) (Object) this;
        this.dataTracker.set(HEADING, this.getYaw());
        double vx = PantoCollisions.getWorldVx(self, this.drive);
        double vz = PantoCollisions.getWorldVz(self, this.drive);
        this.dataTracker.set(KPH, Drive.display(vx, vz));
    }

    @Inject(method = "readCustomDataFromNbt", at = @At("TAIL"))
    private void pantoCollisions$readDamageNbt(NbtCompound nbt, CallbackInfo ci) {
        this.pantoCollisions$damageHits = Math.max(0, Math.min(CollisionConfig.MAX_DAMAGE_HITS, nbt.getInt("PantoDamageHits")));
        this.pantoCollisions$wrecked = nbt.getBoolean("PantoWrecked");
        this.pantoCollisions$dentPitch = nbt.getFloat("PantoDentPitch");
        this.pantoCollisions$dentRoll = nbt.getFloat("PantoDentRoll");

        this.pantoCollisions$dents.clear();
        if (nbt.contains("PantoDents", NbtElement.LIST_TYPE)) {
            NbtList list = nbt.getList("PantoDents", NbtElement.COMPOUND_TYPE);
            int start = Math.max(0, list.size() - Dent.MAX_DENTS);
            for (int i = start; i < list.size(); i++) {
                NbtCompound c = list.getCompound(i);
                this.pantoCollisions$dents.add(new Dent(
                        c.getFloat("x"),
                        c.getFloat("y"),
                        c.getFloat("z"),
                        c.getFloat("dx"),
                        c.getFloat("dy"),
                        c.getFloat("dz"),
                        c.getFloat("s"),
                        c.getFloat("r")
                ));
            }
        }
    }

    @Inject(method = "writeCustomDataToNbt", at = @At("TAIL"))
    private void pantoCollisions$writeDamageNbt(NbtCompound nbt, CallbackInfo ci) {
        nbt.putInt("PantoDamageHits", this.pantoCollisions$damageHits);
        nbt.putBoolean("PantoWrecked", this.pantoCollisions$wrecked);
        nbt.putFloat("PantoDentPitch", this.pantoCollisions$dentPitch);
        nbt.putFloat("PantoDentRoll", this.pantoCollisions$dentRoll);

        if (!this.pantoCollisions$dents.isEmpty()) {
            NbtList list = new NbtList();
            for (Dent d : this.pantoCollisions$dents) {
                NbtCompound c = new NbtCompound();
                c.putFloat("x", d.localX());
                c.putFloat("y", d.localY());
                c.putFloat("z", d.localZ());
                c.putFloat("dx", d.dirX());
                c.putFloat("dy", d.dirY());
                c.putFloat("dz", d.dirZ());
                c.putFloat("s", d.strength());
                c.putFloat("r", d.radius());
                list.add(c);
            }
            nbt.put("PantoDents", list);
        }
    }

    @Inject(method = "input", at = @At("HEAD"), cancellable = true, remap = false)
    private void pantoCollisions$blockInputWhenWrecked(PlayerEntity player, int keyMask, CallbackInfo ci) {
        if (this.pantoCollisions$wrecked) {
            this.keys = 0;
            this.boostRequested = false;
            ci.cancel();
        }
    }

    @Inject(method = "interact", at = @At("HEAD"), cancellable = true)
    private void pantoCollisions$blockEnterWhenWrecked(PlayerEntity player, Hand hand, CallbackInfoReturnable<ActionResult> cir) {
        if (!this.pantoCollisions$wrecked) return;
        if (player.isSneaking() && player.isCreative()) {
            return;
        }
        if (!this.getWorld().isClient) {
            player.sendMessage(Text.literal("§cМашина уничтожена и больше не заводится!"), true);
        }
        cir.setReturnValue(ActionResult.FAIL);
    }

    @Inject(method = "tick", at = @At("HEAD"))
    private void pantoCollisions$beforeTick(CallbackInfo ci) {
        if (this.getWorld().isClient) return;

        if (this.pantoCollisions$dentCooldown > 0) this.pantoCollisions$dentCooldown--;
        if (this.pantoCollisions$bumpCooldown > 0) this.pantoCollisions$bumpCooldown--;

        Pico self = (Pico) (Object) this;
        if (this.pantoCollisions$wrecked) {
            if (self.hasPassengers()) {
                self.removeAllPassengers();
            }
            PantoCollisions.freezeWreckedCar(self, this);
            this.pantoCollisions$preTickSpeed = 0.0;
            this.pantoCollisions$preTickVx = 0.0;
            this.pantoCollisions$preTickVz = 0.0;
        } else {
            this.pantoCollisions$preTickVx = PantoCollisions.getWorldVx(self, this.drive);
            this.pantoCollisions$preTickVz = PantoCollisions.getWorldVz(self, this.drive);
            this.pantoCollisions$preTickSpeed = Math.hypot(this.pantoCollisions$preTickVx, this.pantoCollisions$preTickVz);
        }
    }

    @Inject(method = "tick", at = @At("TAIL"))
    private void pantoCollisions$afterTick(CallbackInfo ci) {
        if (!(this.getWorld() instanceof ServerWorld serverWorld)) return;

        Pico self = (Pico) (Object) this;
        if (this.pantoCollisions$wrecked) {
            PantoCollisions.freezeWreckedCar(self, this);
            PantoCollisions.tickWreckedEffects(self, serverWorld);
            return;
        }

        // Столкновение со стеной (блоком): точная сторона удара определяется вектором скорости ДО удара
        if (this.horizontalCollision && this.pantoCollisions$preTickSpeed >= CollisionConfig.BLOCK_HIT_MIN_SPEED) {
            double dirLen = Math.max(1e-4, this.pantoCollisions$preTickSpeed);
            double hitX = this.getX() + (this.pantoCollisions$preTickVx / dirLen) * 1.25;
            double hitZ = this.getZ() + (this.pantoCollisions$preTickVz / dirLen) * 1.25;
            PantoCollisions.applyCarDamage(self, this, serverWorld, 1, hitX, hitZ, this.pantoCollisions$preTickSpeed);
            if (this.pantoCollisions$wrecked) return;
        }

        // Столкновение с мобами и игроками
        PantoCollisions.handleLivingCollisions(self, this, serverWorld, this.pantoCollisions$preTickSpeed);
        if (this.pantoCollisions$wrecked) return;

        // Столкновение с другими машинами (стиль GTA Online «Смартики»)
        PantoCollisions.handleCarCollisions(self, this, serverWorld);
    }
}
