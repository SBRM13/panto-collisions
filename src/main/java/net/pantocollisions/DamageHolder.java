package net.pantocollisions;

import pico.Drive;

public interface DamageHolder {
    int pantoCollisions$getDamageHits();
    void pantoCollisions$setDamageHits(int hits);

    boolean pantoCollisions$isWrecked();
    void pantoCollisions$setWrecked(boolean wrecked);

    float pantoCollisions$getDentPitch();
    void pantoCollisions$setDentPitch(float pitch);

    float pantoCollisions$getDentRoll();
    void pantoCollisions$setDentRoll(float roll);

    int pantoCollisions$getDentCooldown();
    void pantoCollisions$setDentCooldown(int ticks);

    int pantoCollisions$getBumpCooldown();
    void pantoCollisions$setBumpCooldown(int ticks);

    Drive pantoCollisions$getDrive();
    void pantoCollisions$clearInputs();
    void pantoCollisions$syncMotionTrackers();
}
