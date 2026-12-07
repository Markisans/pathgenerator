package name.modid;

public enum HologramColor {
    CYAN("Cyan", 0.20f, 0.88f, 1.00f, 0xFF33E0FF),
    EMERALD("Emerald", 0.20f, 0.95f, 0.50f, 0xFF33F280),
    GOLD("Gold", 1.00f, 0.82f, 0.20f, 0xFFFFD133),
    MAGENTA("Magenta", 0.95f, 0.35f, 0.95f, 0xFFF259F2),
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
