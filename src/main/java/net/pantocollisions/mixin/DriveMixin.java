package net.pantocollisions.mixin;

import net.pantocollisions.DriveAccess;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import pico.Drive;

@Mixin(value = Drive.class, remap = false)
public abstract class DriveMixin implements DriveAccess {
    @Shadow
    double lateral;

    @Shadow
    double spin;

    @Override
    public double pantoCollisions$getLateral() {
        return this.lateral;
    }

    @Override
    public void pantoCollisions$setLateral(double value) {
        this.lateral = value;
    }

    @Override
    public double pantoCollisions$getSpin() {
        return this.spin;
    }

    @Override
    public void pantoCollisions$setSpin(double value) {
        this.spin = value;
    }
}
