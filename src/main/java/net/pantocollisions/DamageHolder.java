package net.pantocollisions;

import pico.Drive;

import java.util.List;

public interface DamageHolder {
    int pantoCollisions$getDamageHits();
    void pantoCollisions$setDamageHits(int hits);

    boolean pantoCollisions$isWrecked();
    void pantoCollisions$setWrecked(boolean wrecked);

    float pantoCollisions$getDentPitch();
    void pantoCollisions$setDentPitch(float pitch);

    float pantoCollisions$getDentRoll();
    void pantoCollisions$setDentRoll(float roll);

    List<Dent> pantoCollisions$getDents();
    void pantoCollisions$addDent(Dent dent);
    void pantoCollisions$setDents(List<Dent> dents);

    int pantoCollisions$getDentCooldown();
    void pantoCollisions$setDentCooldown(int ticks);

    int pantoCollisions$getBumpCooldown();
    void pantoCollisions$setBumpCooldown(int ticks);

    Drive pantoCollisions$getDrive();
    void pantoCollisions$clearInputs();
    void pantoCollisions$syncMotionTrackers();
}
