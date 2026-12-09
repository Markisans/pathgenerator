package name.modid;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

public class PathState {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    public static final int MAX_WIDTH = 25;
    public static final int MAX_HEIGHT = 32;
    public static final int MIN_CURVE_OFFSET = -30;
    public static final int MAX_CURVE_OFFSET = 30;
    public static final int MIN_OPACITY = 15;
    public static final int MAX_OPACITY = 80;
    public static final int MIN_RENDER_DIST = 64;
    public static final int MAX_RENDER_DIST = 256;

    private boolean enabled = true;
    private ShapeMode mode = ShapeMode.NATURAL_PATH;
    private HologramColor color = HologramColor.CYAN;
    private int width = 3;
    private int height = 1;
    private int curveOffset = 3;
    private int naturalRoughness = 35;
    private boolean followTerrain = true;
    private boolean buildAboveGround = false;
    private boolean filled = false;
    private boolean hidePlacedBlocks = true;
    private boolean livePreview = true;
    private int opacity = 40;
    private int renderDistance = 128;
    private long seed = 1337L;
    private long lastToggleTimeMs = 0L;
    private boolean truncated = false;
    private long stateVersion = 1L;

    private final List<BlockPos> points = new ArrayList<>();
    private final Set<BlockPos> cachedBlocks = new LinkedHashSet<>();
    private final Map<BlockPos, BlockState> initialStates = new HashMap<>();
    private final Map<Long, Integer> lockedHeights = new HashMap<>();

    // Cached live-preview state so preview only recomputes when crosshair block or settings change
    private BlockPos lastPreviewTarget = null;
    private long lastPreviewVersion = -1L;
    private boolean lastPreviewActive = false;
    private final Set<BlockPos> cachedPreviewBlocks = new LinkedHashSet<>();

    public record PresetInfo(String name, String modeName, int pointCount) {}

    public boolean isEnabled() { return enabled; }
    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
        this.lastToggleTimeMs = System.currentTimeMillis();
        bumpVersion();
    }
    public void toggleEnabled() { setEnabled(!this.enabled); }
    public long getLastToggleTimeMs() { return lastToggleTimeMs; }

    public ShapeMode getMode() { return mode; }
    public void setMode(ShapeMode mode, Level level) {
        this.mode = mode;
        recalculate(level);
    }

    public HologramColor getColor() { return color; }
    public void nextColor() {
        this.color = this.color.next();
        bumpVersion();
    }

    public int getWidth() { return width; }
    public void setWidth(int width, Level level) {
        this.width = Math.max(1, Math.min(MAX_WIDTH, width));
        recalculate(level);
    }

    public int getHeight() { return height; }
    public void setHeight(int height, Level level) {
        this.height = Math.max(1, Math.min(MAX_HEIGHT, height));
        recalculate(level);
    }

    public int getCurveOffset() { return curveOffset; }
    public void setCurveOffset(int curveOffset, Level level) {
        this.curveOffset = Math.max(MIN_CURVE_OFFSET, Math.min(MAX_CURVE_OFFSET, curveOffset));
        recalculate(level);
    }

    public int getNaturalRoughness() { return naturalRoughness; }
    public void setNaturalRoughness(int roughness, Level level) {
        this.naturalRoughness = Math.max(0, Math.min(100, roughness));
        recalculate(level);
    }

    public boolean isFollowTerrain() { return followTerrain; }
    public void toggleFollowTerrain(Level level) {
        this.followTerrain = !this.followTerrain;
        recalculate(level);
    }

    public boolean isBuildAboveGround() { return buildAboveGround; }
    public void toggleBuildAboveGround(Level level) {
        this.buildAboveGround = !this.buildAboveGround;
        recalculate(level);
    }

    public boolean isFilled() { return filled; }
    public void toggleFilled(Level level) {
        this.filled = !this.filled;
        recalculate(level);
    }

    public boolean isHidePlacedBlocks() { return hidePlacedBlocks; }
    public void toggleHidePlacedBlocks() {
        this.hidePlacedBlocks = !this.hidePlacedBlocks;
        bumpVersion();
    }

    public boolean isLivePreview() { return livePreview; }
    public void toggleLivePreview() {
        this.livePreview = !this.livePreview;
        clearPreviewCache();
    }

    public int getOpacity() { return opacity; }
    public void setOpacity(int opacity) {
        this.opacity = Math.max(MIN_OPACITY, Math.min(MAX_OPACITY, opacity));
        bumpVersion();
    }

    public int getRenderDistance() { return renderDistance; }
    public void setRenderDistance(int renderDistance) {
        this.renderDistance = Math.max(MIN_RENDER_DIST, Math.min(MAX_RENDER_DIST, renderDistance));
        bumpVersion();
    }

    public long getSeed() { return seed; }
    public void rerollSeed(Level level) {
        this.seed = System.nanoTime() ^ (this.seed * 31L);
        recalculate(level);
    }

    public boolean isTruncated() { return truncated; }
    public long getStateVersion() { return stateVersion; }

    public List<BlockPos> getPoints() { return Collections.unmodifiableList(points); }
    public Set<BlockPos> getCachedBlocks() { return Collections.unmodifiableSet(cachedBlocks); }
    public Map<Long, Integer> getLockedHeights() { return lockedHeights; }

    private void bumpVersion() {
        this.stateVersion++;
    }

    private void clearPreviewCache() {
        this.lastPreviewTarget = null;
        this.lastPreviewVersion = -1L;
        this.lastPreviewActive = false;
        this.cachedPreviewBlocks.clear();
    }

    /**
     * Unified Smart Auto-Hide:
     * - Air / non-solid (e.g. dug-out dirt waiting for gravel) stays VISIBLE.
     * - Positions that started as air (+1Y, Arch, Extrude) hide once filled with any solid block.
     * - Positions that started as ground blocks (e.g. grass) hide once replaced with a different solid block (e.g. dirt_path / cobble).
     */
    public boolean shouldHideBlock(Level level, BlockPos pos) {
        if (!hidePlacedBlocks || level == null) {
            return false;
        }
        BlockState current = level.getBlockState(pos);
        if (!current.blocksMotion()) {
            return false;
        }
        BlockState initial = initialStates.get(pos);
        if (initial == null || !initial.blocksMotion()) {
            return true;
        }
        return !current.equals(initial);
    }

    public void setFirstPoint(BlockPos pos, Level level) {
        points.clear();
        lockedHeights.clear();
        initialStates.clear();
        points.add(pos.immutable());
        recalculate(level);
    }

    public void addPoint(BlockPos pos, Level level) {
        if (!mode.supportsMultiPoint() && points.size() >= 2) {
            points.set(1, pos.immutable());
        } else {
            points.add(pos.immutable());
        }
        recalculate(level);
    }

    public boolean nudgePoint(int index, int dx, int dy, int dz, Level level) {
        if (index < 0 || index >= points.size()) return false;
        BlockPos oldPos = points.get(index);
        points.set(index, oldPos.offset(dx, dy, dz).immutable());
        recalculate(level);
        return true;
    }

    public boolean undoLastPoint(Level level) {
        if (points.isEmpty()) return false;
        points.remove(points.size() - 1);
        recalculate(level);
        return true;
    }

    public void clearPoints() {
        points.clear();
        cachedBlocks.clear();
        initialStates.clear();
        lockedHeights.clear();
        truncated = false;
        clearPreviewCache();
        bumpVersion();
    }

    /**
     * Explicitly rescans terrain heights and initial block states from scratch
     * (useful after intentionally terraforming/flattening an area).
     */
    public void refreshTerrain(Level level) {
        lockedHeights.clear();
        initialStates.clear();
        recalculate(level);
    }

    public void recalculate(Level level) {
        cachedBlocks.clear();
        truncated = false;
        bumpVersion();
        clearPreviewCache();
        if (points.size() < 2) return;

        ShapeCalculator.ComputeResult res = ShapeCalculator.compute(this, points, level, true);
        cachedBlocks.addAll(res.blocks());
        truncated = res.truncated();

        // Persistent initialStates (putIfAbsent) so progress is NOT wiped when adding points or tweaking settings
        if (level != null) {
            for (BlockPos pos : cachedBlocks) {
                initialStates.putIfAbsent(pos, level.getBlockState(pos));
            }
        }
    }

    public Set<BlockPos> getOrComputePreview(BlockPos hoveredTarget, Level level) {
        if (!livePreview || hoveredTarget == null || level == null || points.isEmpty()) {
            if (lastPreviewActive) clearPreviewCache();
            return Set.of();
        }
        if (hoveredTarget.equals(lastPreviewTarget) && stateVersion == lastPreviewVersion && lastPreviewActive) {
            return cachedPreviewBlocks;
        }

        List<BlockPos> previewPts = new ArrayList<>(points);
        if (!mode.supportsMultiPoint() && previewPts.size() >= 2) {
            previewPts.set(1, hoveredTarget);
        } else {
            previewPts.add(hoveredTarget);
        }

        cachedPreviewBlocks.clear();
        if (previewPts.size() >= 2) {
            ShapeCalculator.ComputeResult res = ShapeCalculator.compute(this, previewPts, level, false);
            cachedPreviewBlocks.addAll(res.blocks());
        }
        lastPreviewTarget = hoveredTarget.immutable();
        lastPreviewVersion = stateVersion;
        lastPreviewActive = true;
        return cachedPreviewBlocks;
    }

    public int countVisibleBlocks(Level level) {
        if (level == null || !hidePlacedBlocks) {
            return cachedBlocks.size();
        }
        int visible = 0;
        for (BlockPos pos : cachedBlocks) {
            if (!shouldHideBlock(level, pos)) {
                visible++;
            }
        }
        return visible;
    }

    public static String formatBlocksWithStacks(int count) {
        if (count < 64) {
            return count + " blok";
        }
        int stacks = count / 64;
        int rem = count % 64;
        if (rem == 0) {
            return String.format("%d blok (%d stack)", count, stacks);
        }
        return String.format("%d blok (%d stack + %d)", count, stacks, rem);
    }

    public static String sanitizePresetName(String raw) {
        if (raw == null) return "";
        String cleaned = raw.trim().replaceAll("[^a-zA-Z0-9_\- ]", "").replace(' ', '_');
        if (cleaned.length() > 24) {
            cleaned = cleaned.substring(0, 24);
        }
        return cleaned;
    }

    private Path getPresetsDir() {
        return FabricLoader.getInstance().getConfigDir()
                .resolve("pathgenerator")
                .resolve("presets");
    }

    private Path getLegacyPresetFile() {
        return FabricLoader.getInstance().getConfigDir()
                .resolve("pathgenerator")
                .resolve("preset.json");
    }

    private void migrateLegacyPresetIfNeeded() {
        Path legacy = getLegacyPresetFile();
        Path dir = getPresetsDir();
        if (Files.exists(legacy)) {
            try {
                Files.createDirectories(dir);
                Path target = dir.resolve("default.json");
                if (!Files.exists(target)) {
                    Files.copy(legacy, target);
                }
            } catch (IOException ignored) {}
        }
    }

    public List<PresetInfo> listPresets() {
        migrateLegacyPresetIfNeeded();
        List<PresetInfo> list = new ArrayList<>();
        Path dir = getPresetsDir();
        if (!Files.isDirectory(dir)) return list;

        try (Stream<Path> stream = Files.list(dir)) {
            List<Path> files = stream
                    .filter(p -> p.getFileName().toString().endsWith(".json"))
                    .sorted(Comparator.comparing(p -> p.getFileName().toString().toLowerCase()))
                    .toList();
            for (Path file : files) {
                String fname = file.getFileName().toString();
                String name = fname.substring(0, fname.length() - 5);
                String modeName = "?";
                int ptCount = 0;
                try {
                    PresetData data = GSON.fromJson(Files.readString(file), PresetData.class);
                    if (data != null) {
                        modeName = ShapeMode.fromString(data.mode).getDisplayName();
                        ptCount = data.points != null ? data.points.size() : 0;
                    }
                } catch (Exception ignored) {}
                list.add(new PresetInfo(name, modeName, ptCount));
            }
        } catch (IOException ignored) {}
        return list;
    }

    public boolean savePreset(String rawName) {
        String name = sanitizePresetName(rawName);
        if (name.isEmpty()) return false;
        try {
            Path dir = getPresetsDir();
            Files.createDirectories(dir);
            Path file = dir.resolve(name + ".json");

            PresetData data = new PresetData();
            data.mode = mode.name();
            data.color = color.name();
            data.width = width;
            data.height = height;
            data.curveOffset = curveOffset;
            data.naturalRoughness = naturalRoughness;
            data.followTerrain = followTerrain;
            data.buildAboveGround = buildAboveGround;
            data.filled = filled;
            data.hidePlacedBlocks = hidePlacedBlocks;
            data.livePreview = livePreview;
            data.opacity = opacity;
            data.renderDistance = renderDistance;
            data.seed = seed;
            data.points = new ArrayList<>();
            for (BlockPos p : points) {
                data.points.add(new int[]{p.getX(), p.getY(), p.getZ()});
            }
            data.lockedHeights = new HashMap<>();
            for (Map.Entry<Long, Integer> e : lockedHeights.entrySet()) {
                int x = ShapeCalculator.unpackX(e.getKey());
                int z = ShapeCalculator.unpackZ(e.getKey());
                data.lockedHeights.put(x + "," + z, e.getValue());
            }

            Files.writeString(file, GSON.toJson(data));
            return true;
        } catch (IOException e) {
            return false;
        }
    }

    public boolean loadPreset(String rawName, Level level) {
        migrateLegacyPresetIfNeeded();
        String name = sanitizePresetName(rawName);
        if (name.isEmpty()) return false;
        try {
            Path file = getPresetsDir().resolve(name + ".json");
            if (!Files.exists(file)) return false;

            PresetData data = GSON.fromJson(Files.readString(file), PresetData.class);
            if (data == null) return false;

            this.mode = ShapeMode.fromString(data.mode);
            try { this.color = HologramColor.valueOf(data.color); } catch (Exception ignored) {}
            this.width = Math.max(1, Math.min(MAX_WIDTH, data.width > 0 ? data.width : 3));
            this.height = Math.max(1, Math.min(MAX_HEIGHT, data.height > 0 ? data.height : 1));
            this.curveOffset = Math.max(MIN_CURVE_OFFSET, Math.min(MAX_CURVE_OFFSET, data.curveOffset));
            this.naturalRoughness = Math.max(0, Math.min(100, data.naturalRoughness));
            this.followTerrain = data.followTerrain;
            this.buildAboveGround = data.buildAboveGround;
            this.filled = data.filled;
            this.hidePlacedBlocks = data.hidePlacedBlocks;
            this.livePreview = data.livePreview;
            this.opacity = Math.max(MIN_OPACITY, Math.min(MAX_OPACITY, data.opacity > 0 ? data.opacity : 40));
            this.renderDistance = Math.max(MIN_RENDER_DIST, Math.min(MAX_RENDER_DIST, data.renderDistance > 0 ? data.renderDistance : 128));
            this.seed = data.seed;

            this.points.clear();
            this.initialStates.clear();
            this.lockedHeights.clear();

            if (data.points != null) {
                for (int[] coords : data.points) {
                    if (coords != null && coords.length == 3) {
                        this.points.add(new BlockPos(coords[0], coords[1], coords[2]));
                    }
                }
            }
            if (data.lockedHeights != null) {
                for (Map.Entry<String, Integer> e : data.lockedHeights.entrySet()) {
                    String[] parts = e.getKey().split(",");
                    if (parts.length == 2 && e.getValue() != null) {
                        try {
                            int x = Integer.parseInt(parts[0]);
                            int z = Integer.parseInt(parts[1]);
                            this.lockedHeights.put(ShapeCalculator.packXZ(x, z), e.getValue());
                        } catch (NumberFormatException ignored) {}
                    }
                }
            }
            recalculate(level);
            return true;
        } catch (IOException e) {
            return false;
        }
    }

    public boolean deletePreset(String rawName) {
        String name = sanitizePresetName(rawName);
        if (name.isEmpty()) return false;
        try {
            Path file = getPresetsDir().resolve(name + ".json");
            return Files.deleteIfExists(file);
        } catch (IOException e) {
            return false;
        }
    }

    private static class PresetData {
        String mode;
        String color;
        int width = 3;
        int height = 1;
        int curveOffset = 3;
        int naturalRoughness = 35;
        boolean followTerrain = true;
        boolean buildAboveGround = false;
        boolean filled = false;
        boolean hidePlacedBlocks = true;
        boolean livePreview = true;
        int opacity = 40;
        int renderDistance = 128;
        long seed = 1337L;
        List<int[]> points;
        Map<String, Integer> lockedHeights;
    }
}
