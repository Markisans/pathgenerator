package name.modid;

public enum ShapeMode {
    NATURAL_PATH("Natural Path", true),
    CURVE("Curve", true),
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

    public ShapeMode next() {
        ShapeMode[] values = values();
        return values[(this.ordinal() + 1) % values.length];
    }

    public static ShapeMode fromString(String name) {
        for (ShapeMode m : values()) {
            if (m.name().equalsIgnoreCase(name) || m.displayName.replace(" ", "_").equalsIgnoreCase(name)) {
                return m;
            }
        }
        return NATURAL_PATH;
    }
}
