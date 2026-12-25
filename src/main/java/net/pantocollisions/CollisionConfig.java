package net.pantocollisions;

/**
 * Централизованные настройки физики столкновений, урона и деформации для Benefactor Panto.
 * Все скорости указаны в блоках за тик (1 блок/тик ≈ 72 км/ч по спидометру мода).
 */
public final class CollisionConfig {
    private CollisionConfig() {}

    // --- Коллизии с мобами и игроками ---
    /** Насколько расширять хитбокс машины при проверке столкновений с мобами/игроками */
    public static final double MOB_BOX_EXPAND_XZ = 0.28;
    public static final double MOB_BOX_EXPAND_Y = 0.25;
    /** Минимальная скорость для нанесения урона (~16 км/ч) */
    public static final double MIN_DAMAGE_SPEED = 0.22;
    /** Скорость, при которой моб/игрок погибает мгновенно (~45 км/ч) */
    public static final double INSTAKILL_SPEED = 0.62;
    /** Базовый урон при столкновении на MIN_DAMAGE_SPEED */
    public static final float BASE_DAMAGE = 4.0f;
    /** Множитель дополнительного урона за каждую единицу скорости сверх порога */
    public static final float DAMAGE_PER_SPEED = 45.0f;
    /** Кулдаун (в тиках) повторного урона по одной и той же цели */
    public static final int ENTITY_HIT_COOLDOWN_TICKS = 10;
    /** Кулдаун (в тиках) повторного получения вмятины самой машиной */
    public static final int CAR_DENT_COOLDOWN_TICKS = 6;

    // --- Особые мобы ---
    /** Сила взрыва обычного крипера (как в ванили = 3.0) */
    public static final float CREEPER_EXPLOSION_POWER = 3.0f;
    /** Сила взрыва заряженного крипера */
    public static final float CHARGED_CREEPER_EXPLOSION_POWER = 6.0f;
    /** Количество вмятин от взрыва крипера */
    public static final int CREEPER_EXTRA_DENTS = 3;
    /** Базовый коэффициент отскока машины от слайма */
    public static final double SLIME_BOUNCE_MULTIPLIER = 0.85;
    /** Минимальный обратный импульс от слайма */
    public static final double SLIME_MIN_BOUNCE_SPEED = 0.20;
    /** Небольшой подброс вверх при отскоке от слайма */
    public static final double SLIME_BOUNCE_UP = 0.16;

    // --- Столкновения машина-в-машину (стиль GTA Online «Смартики») ---
    /** Минимальная относительная скорость для сильного откидывания второй машины */
    public static final double CAR_BUMP_MIN_REL_SPEED = 0.06;
    /** Множитель откидывания второй машины от удара */
    public static final double CAR_BUMP_KNOCKBACK = 1.15;
    /** Максимальная скорость откидывания второй машины */
    public static final double CAR_BUMP_MAX_IMPULSE = 0.75;
    /** Подброс вверх при сильном ударе машина-в-машину */
    public static final double CAR_BUMP_POP_UP = 0.11;
    /** Минимальная относительная скорость для получения вмятины при ударе машин */
    public static final double CAR_DENT_MIN_REL_SPEED = 0.10;
    /** Кулдаун (в тиках) между ударами для пары машин */
    public static final int CAR_BUMP_COOLDOWN_TICKS = 6;

    // --- Столкновения с блоками ---
    /** Минимальная скорость до удара о стену для получения вмятины (~11 км/ч) */
    public static final double BLOCK_HIT_MIN_SPEED = 0.15;

    // --- Прочность и взрыв машины ---
    /** Максимальное количество накопленных вмятин/столкновений до взрыва */
    public static final int MAX_DAMAGE_HITS = 12;
    /** Сила взрыва машины при достижении лимита повреждений */
    public static final float WRECK_EXPLOSION_POWER = 3.2f;
}
