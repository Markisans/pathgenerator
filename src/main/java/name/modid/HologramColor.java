package name.modid;

public enum HologramColor {
    CYAN("Cyan", 0.15f, 0.85f, 1.00f, 0xFF26D9FF),
    EMERALD("Emerald", 0.20f, 0.95f, 0.45f, 0xFF33F273),
    GOLD("Gold", 1.00f, 0.80f, 0.15f, 0xFFFFCC26),
    MAGENTA("Magenta", 0.95f, 0.30f, 0.95f, 0xFFF24DF2),
    WHITE("White", 0.95f, 0.95f, 1.00f, 0xFFF2F2FF);

    public final String displayName;
    public final float r;
    public final float g;
    public final float b;
    public final int argb;

    HologramColor(String displayName, float r, float g, float b, int argb) {
        this.displayName = displayName;
        this.r = r;
        this.g = g;
        this.b = b;
        this.argb = argb;
    }

    public HologramColor next() {
        HologramColor[] vals = values();
        return vals[(this.ordinal() + 1) % vals.length];
    }
}
