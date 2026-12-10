package name.modid;

public enum ShapeMode {
    NATURAL_PATH("Natural Path", true),
    CURVE("Curve", true),
    ARCH("Arch", false),
    CIRCLE("Circle", false),
    SQUARE("Square", false);

    private final String displayName;
    private final boolean multiPoint;

    ShapeMode(String displayName, boolean multiPoint) {
        this.displayName = displayName;
        this.multiPoint = multiPoint;
    }

    public String getDisplayName() {
        return displayName;
    }

    public boolean supportsMultiPoint() {
        return multiPoint;
    }

    public boolean supportsFill() {
        return this == CIRCLE || this == SQUARE;
    }

    public boolean supportsCurveOffset() {
        return this == NATURAL_PATH || this == CURVE || this == ARCH;
    }

    public ShapeMode next() {
        ShapeMode[] values = values();
        return values[(this.ordinal() + 1) % values.length];
    }

    public static ShapeMode tryFromString(String name) {
        if (name == null || name.isBlank()) return null;
        String norm = name.trim();
        for (ShapeMode m : values()) {
            if (m.name().equalsIgnoreCase(norm) || m.displayName.replace(" ", "_").equalsIgnoreCase(norm)) {
                return m;
            }
        }
        return null;
    }

    public static ShapeMode fromString(String name) {
        ShapeMode found = tryFromString(name);
        return found != null ? found : NATURAL_PATH;
    }
}
