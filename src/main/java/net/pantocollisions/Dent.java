package net.pantocollisions;

/**
 * Одна локальная вмятина на кузове машины в её локальных координатах:
 * +Z = перед (нос/капот), -Z = зад, +X = правый борт, -X = левый борт, +Y = вверх.
 */
public record Dent(
        float localX,
        float localY,
        float localZ,
        float dirX,
        float dirY,
        float dirZ,
        float strength,
        float radius
) {
    public static final int MAX_DENTS = 20;
}
