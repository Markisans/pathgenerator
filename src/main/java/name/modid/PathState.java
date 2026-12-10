package name.modid;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;

import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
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
    public static final int DEFAULT_SPLINE_TENSION = 50;
    public static final int MIN_OPACITY = 15;
    public static final int MAX_OPACITY = 80;
    public static final int MIN_RENDER_DIST = 64;
    public static final int MAX_RENDER_DIST = 256;

    public static final int FACE_UP = 1;
    public static final int FACE_DOWN = 2;
    public static final int FACE_NORTH = 4;
    public static final int FACE_SOUTH = 8;
    public static final int FACE_WEST = 16;
    public static final int FACE_EAST = 32;

    public static final int EXP_NORTH = 1;
    public static final int EXP_SOUTH = 2;
    public static final int EXP_WEST = 4;
    public static final int EXP_EAST = 8;

    private static final int SCAN_BUDGET_PER_TICK = 2048;
    private static final int MAX_PENDING_LOCAL_CHECKS = 32;
    private static final int LOCAL_CHECK_TTL_TICKS = 6;
    private static final int MAX_UNDO_HISTORY = 25;
    private static final int MAX_HEAVY_UNDO_SNAPSHOTS = 8;
    private static final int MAX_INITIAL_STATE_SNAPSHOT_SIZE = 20_000;
    private static final int INITIAL_STATES_MIN_PRUNE_THRESHOLD = 32_768;
    private static final int INITIAL_STATES_HARD_CAP = 131_072;
    private static final int INITIAL_STATES_KEEP_MARGIN = 32;

    public enum HudPosition {
        TOP_CENTER("Atas Tengah", "Atas"),
        TOP_LEFT("Kiri Atas", "Kiri"),
        TOP_RIGHT("Kanan Atas", "Kanan"),
        ABOVE_HOTBAR("Atas Hotbar", "Bawah"),
        HIDDEN("Tersembunyi", "OFF");

        private final String displayName;
        private final String shortName;

        HudPosition(String displayName, String shortName) {
            this.displayName = displayName;
            this.shortName = shortName;
        }

        public String getDisplayName() { return displayName; }
        public String getShortName() { return shortName; }

        public HudPosition next() {
            HudPosition[] vals = values();
            return vals[(this.ordinal() + 1) % vals.length];
        }

        public static HudPosition tryFromString(String raw) {
            if (raw == null || raw.isBlank()) return null;
            String n = raw.trim().toLowerCase();
            return switch (n) {
                case "top", "top_center", "atas" -> TOP_CENTER;
                case "left", "top_left", "kiri" -> TOP_LEFT;
                case "right", "top_right", "kanan" -> TOP_RIGHT;
                case "bottom", "above_hotbar", "bawah", "hotbar" -> ABOVE_HOTBAR;
                case "off", "hide", "hidden", "sembunyi" -> HIDDEN;
                default -> null;
            };
        }

        public static HudPosition fromString(String raw) {
            HudPosition found = tryFromString(raw);
            return found != null ? found : TOP_CENTER;
        }
    }

    public enum LayerMode {
        ALL("Semua"),
        SINGLE("1 Layer Y"),
        BELOW_EQUAL("<= Layer Y");

        private final String displayName;

        LayerMode(String displayName) {
            this.displayName = displayName;
        }

        public String getDisplayName() {
            return displayName;
        }

        public LayerMode next() {
            LayerMode[] vals = values();
            return vals[(this.ordinal() + 1) % vals.length];
        }

        public static LayerMode fromString(String raw) {
            if (raw == null) return ALL;
            for (LayerMode m : values()) {
                if (m.name().equalsIgnoreCase(raw.trim())) return m;
            }
            return ALL;
        }
    }

    public record PresetInfo(String name, String modeName, int pointCount) {}

    public record RenderBlock(int x, int y, int z, boolean inAir, int faceMask, int neighborMask, int exposedMask) {}

    public static final class BlockSnapshot {
        final String blockKey;
        final boolean solid;
        transient Block cachedBlock;

        BlockSnapshot(String blockKey, boolean solid, Block cachedBlock) {
            this.blockKey = blockKey;
            this.solid = solid;
            this.cachedBlock = cachedBlock;
        }
    }

    private static final class UndoSnapshot {
        final String actionLabel;
        final ShapeMode mode;
        final int width;
        final int height;
        final int curveOffset;
        final int splineTension;
        final int naturalRoughness;
        final boolean followTerrain;
        final boolean caveMode;
        final boolean buildAboveGround;
        final boolean filled;
        final LayerMode layerMode;
        final int activeLayerY;
        final long seed;
        final int selectedPointIndex;
        final List<BlockPos> points;
        final Map<Long, Integer> lockedHeights;
        Map<BlockPos, BlockSnapshot> initialStates;

        UndoSnapshot(String actionLabel, PathState s, boolean captureInitialStates) {
            this.actionLabel = actionLabel;
            this.mode = s.mode;
            this.width = s.width;
            this.height = s.height;
            this.curveOffset = s.curveOffset;
            this.splineTension = s.splineTension;
            this.naturalRoughness = s.naturalRoughness;
            this.followTerrain = s.followTerrain;
            this.caveMode = s.caveMode;
            this.buildAboveGround = s.buildAboveGround;
            this.filled = s.filled;
            this.layerMode = s.layerMode;
            this.activeLayerY = s.activeLayerY;
            this.seed = s.seed;
            this.selectedPointIndex = s.selectedPointIndex;
            this.points = new ArrayList<>(s.points);
            this.lockedHeights = new HashMap<>(s.lockedHeights);
            if (captureInitialStates && s.initialStates.size() <= MAX_INITIAL_STATE_SNAPSHOT_SIZE) {
                this.initialStates = new HashMap<>(s.initialStates);
            } else {
                this.initialStates = null;
            }
        }
    }

    // Global display & UX preferences (stored exclusively in settings.json; never overwritten by sessions/presets)
    private boolean enabled = true;
    private HologramColor color = HologramColor.CYAN;
    private boolean hidePlacedBlocks = true;
    private boolean livePreview = true;
    private int opacity = 40;
    private int renderDistance = 128;
    private HudPosition hudPosition = HudPosition.TOP_CENTER;
    private boolean nudgeAllMode = false;
    private long lastToggleTimeMs = 0L;

    // Project / hologram geometry state (saved per world+dimension session & manual presets)
    private ShapeMode mode = ShapeMode.NATURAL_PATH;
    private int width = 3;
    private int height = 1;
    private int curveOffset = 3;
    private int splineTension = DEFAULT_SPLINE_TENSION;
    private int naturalRoughness = 35;
    private boolean followTerrain = true;
    private boolean caveMode = false;
    private boolean buildAboveGround = false;
    private boolean filled = false;
    private LayerMode layerMode = LayerMode.ALL;
    private int activeLayerY = 64;
    private long seed = 1337L;
    private boolean truncated = false;
    private long stateVersion = 1L;

    private int selectedPointIndex = -1;
    private final List<BlockPos> points = new ArrayList<>();
    private final Deque<UndoSnapshot> undoHistory = new ArrayDeque<>();
    private String lastUndoGroupKey = null;
    private long lastUndoTimeMs = 0L;
    private final Set<BlockPos> cachedBlocks = new LinkedHashSet<>();
    private final Map<BlockPos, BlockSnapshot> initialStates = new HashMap<>();
    private final Map<Long, Integer> lockedHeights = new HashMap<>();
    private final Set<Long> unloadedChunks = new HashSet<>();

    // Cached bounding box for fast proximity & layer bounds checks
    private int minBlockX = 0, maxBlockX = 0;
    private int minBlockY = 0, maxBlockY = 0;
    private int minBlockZ = 0, maxBlockZ = 0;
    private boolean hasBlockBounds = false;

    // Incremental O(1)-lookup render cache (instant local Auto-Hide + zero full-mesh rebuild stutter)
    private BlockPos[] cachedBlockArray = new BlockPos[0];
    private byte[] cachedSignatures = new byte[0];
    private RenderBlock[] cachedRenderSlots = new RenderBlock[0];
    private final Map<BlockPos, Integer> blockIndexMap = new HashMap<>();
    private final Map<BlockPos, Integer> pendingLocalChecks = new HashMap<>();
    private int scanCursor = 0;
    private int chunkRecheckCooldown = 0;

    private List<RenderBlock> cachedRenderBlocks = List.of();
    private Set<BlockPos> cachedVisibleSet = new HashSet<>();
    private int cachedVisibleCount = 0;
    private boolean renderCacheDirty = true;

    // Auto-save debounce state (per world+dimension session + global settings)
    private String activeWorldDimKey = null;
    private boolean sessionDirty = false;
    private boolean settingsDirty = false;
    private int autoSaveCooldownTicks = 0;

    // Cached live-preview render mesh (computed on client tick thread with adaptive throttle)
    private BlockPos currentAimTarget = null;
    private BlockPos lastPreviewTarget = null;
    private long previewRevision = 1L;
    private long lastPreviewRevision = -1L;
    private boolean lastPreviewActive = false;
    private boolean previewTruncated = false;
    private boolean previewSampled = false;
    private int previewUpdateCooldownTicks = 0;
    private List<RenderBlock> cachedPreviewRenderBlocks = List.of();

    public boolean isEnabled() { return enabled; }
    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
        this.lastToggleTimeMs = System.currentTimeMillis();
        markSettingsDirty();
        bumpGeometryVersion();
    }
    public void toggleEnabled() { setEnabled(!this.enabled); }
    public long getLastToggleTimeMs() { return lastToggleTimeMs; }

    public ShapeMode getMode() { return mode; }
    public void setMode(ShapeMode mode, Level level) {
        if (this.mode == mode || mode == null) return;
        if (!points.isEmpty()) pushUndoSnapshot("Ubah Mode", null, 0L, false);
        this.mode = mode;
        clampSelectedPointIndex();
        markSettingsDirty();
        markSessionDirty();
        recalculate(level);
    }

    public HologramColor getColor() { return color; }
    public void nextColor() {
        this.color = this.color.next();
        markSettingsDirty();
        bumpVisualVersion();
    }

    public HudPosition getHudPosition() { return hudPosition; }
    public void setHudPosition(HudPosition pos) {
        if (pos == null) return;
        this.hudPosition = pos;
        markSettingsDirty();
        bumpVisualVersion();
    }
    public void nextHudPosition() {
        setHudPosition(this.hudPosition.next());
    }

    public boolean isNudgeAllMode() { return nudgeAllMode; }
    public void toggleNudgeAllMode() {
        this.nudgeAllMode = !this.nudgeAllMode;
    }

    public int getWidth() { return width; }
    public void setWidth(int width, Level level) {
        int clamped = Math.max(1, Math.min(MAX_WIDTH, width));
        if (clamped == this.width) return;
        if (!points.isEmpty()) pushUndoSnapshot("Ubah Lebar", "slider_width", 800L, false);
        this.width = clamped;
        markSettingsDirty();
        markSessionDirty();
        recalculate(level);
    }

    public int getHeight() { return height; }
    public void setHeight(int height, Level level) {
        int clamped = Math.max(1, Math.min(MAX_HEIGHT, height));
        if (clamped == this.height) return;
        if (!points.isEmpty()) pushUndoSnapshot("Ubah Tinggi", "slider_height", 800L, false);
        this.height = clamped;
        markSettingsDirty();
        markSessionDirty();
        recalculate(level);
    }

    public int getCurveOffset() { return curveOffset; }
    public void setCurveOffset(int curveOffset, Level level) {
        int clamped = Math.max(MIN_CURVE_OFFSET, Math.min(MAX_CURVE_OFFSET, curveOffset));
        if (clamped == this.curveOffset) return;
        if (!points.isEmpty()) pushUndoSnapshot("Ubah Lengkung", "slider_curve", 800L, false);
        this.curveOffset = clamped;
        markSettingsDirty();
        markSessionDirty();
        recalculate(level);
    }

    public int getSplineTension() { return splineTension; }
    public void setSplineTension(int splineTension, Level level) {
        int clamped = Math.max(0, Math.min(100, splineTension));
        if (clamped == this.splineTension) return;
        if (!points.isEmpty()) pushUndoSnapshot("Ubah Tension", "slider_tension", 800L, false);
        this.splineTension = clamped;
        markSettingsDirty();
        markSessionDirty();
        recalculate(level);
    }

    public int getNaturalRoughness() { return naturalRoughness; }
    public void setNaturalRoughness(int roughness, Level level) {
        int clamped = Math.max(0, Math.min(100, roughness));
        if (clamped == this.naturalRoughness) return;
        if (!points.isEmpty()) pushUndoSnapshot("Ubah Natural", "slider_natural", 800L, false);
        this.naturalRoughness = clamped;
        markSettingsDirty();
        markSessionDirty();
        recalculate(level);
    }

    public boolean isFollowTerrain() { return followTerrain; }
    public boolean isCaveMode() { return caveMode; }

    /**
     * Cycles terrain snapping mode: Permukaan (surface-first) -> Gua/Atap (under-roof rock steps) -> OFF.
     */
    public void cycleTerrainMode(Level level) {
        if (!points.isEmpty()) pushUndoSnapshot("Mode Tanah", null, 0L, false);
        if (!followTerrain) {
            followTerrain = true;
            caveMode = false;
        } else if (!caveMode) {
            caveMode = true;
        } else {
            followTerrain = false;
            caveMode = false;
        }
        // Clear locked heights on every mode transition so Permukaan <-> Gua/Atap <-> OFF never carries stale locks
        lockedHeights.clear();
        markSettingsDirty();
        markSessionDirty();
        recalculate(level);
    }

    public boolean isBuildAboveGround() { return buildAboveGround; }
    public void toggleBuildAboveGround(Level level) {
        if (!points.isEmpty()) pushUndoSnapshot("Ubah Posisi", null, 0L, false);
        this.buildAboveGround = !this.buildAboveGround;
        markSettingsDirty();
        markSessionDirty();
        recalculate(level);
    }

    public boolean isFilled() { return filled; }
    public void toggleFilled(Level level) {
        if (!points.isEmpty()) pushUndoSnapshot("Ubah Isian", null, 0L, false);
        this.filled = !this.filled;
        markSettingsDirty();
        markSessionDirty();
        recalculate(level);
    }

    public boolean isHidePlacedBlocks() { return hidePlacedBlocks; }
    public void toggleHidePlacedBlocks() {
        this.hidePlacedBlocks = !this.hidePlacedBlocks;
        markSettingsDirty();
        markRenderCacheDirty();
        bumpGeometryVersion();
    }

    public boolean isLivePreview() { return livePreview; }
    public void toggleLivePreview() {
        this.livePreview = !this.livePreview;
        markSettingsDirty();
        clearPreviewCache();
    }

    public int getOpacity() { return opacity; }
    public void setOpacity(int opacity) {
        this.opacity = Math.max(MIN_OPACITY, Math.min(MAX_OPACITY, opacity));
        markSettingsDirty();
        bumpVisualVersion();
    }

    public int getRenderDistance() { return renderDistance; }
    public void setRenderDistance(int renderDistance) {
        this.renderDistance = Math.max(MIN_RENDER_DIST, Math.min(MAX_RENDER_DIST, renderDistance));
        markSettingsDirty();
        bumpVisualVersion();
    }

    public LayerMode getLayerMode() { return layerMode; }
    public void setLayerMode(LayerMode mode) {
        this.layerMode = mode != null ? mode : LayerMode.ALL;
        if (this.layerMode != LayerMode.ALL && hasBlockBounds) {
            if (activeLayerY < minBlockY || activeLayerY > maxBlockY) {
                activeLayerY = minBlockY;
            }
        }
        markSessionDirty();
        markRenderCacheDirty();
        bumpGeometryVersion();
    }
    public void nextLayerMode() {
        setLayerMode(this.layerMode.next());
    }

    public int getActiveLayerY() { return activeLayerY; }
    public void setActiveLayerY(int y) {
        this.activeLayerY = Math.max(-64, Math.min(320, y));
        markSessionDirty();
        markRenderCacheDirty();
        bumpGeometryVersion();
    }

    public void stepLayerY(int delta) {
        if (layerMode == LayerMode.ALL) {
            layerMode = LayerMode.SINGLE;
            if (hasBlockBounds) {
                activeLayerY = delta >= 0 ? minBlockY : maxBlockY;
            }
        } else {
            int nextY = activeLayerY + delta;
            if (hasBlockBounds) {
                nextY = Math.max(minBlockY, Math.min(maxBlockY, nextY));
            } else {
                nextY = Math.max(-64, Math.min(320, nextY));
            }
            activeLayerY = nextY;
        }
        markSessionDirty();
        markRenderCacheDirty();
        bumpGeometryVersion();
    }

    public boolean isInVisibleLayer(int y) {
        return switch (layerMode) {
            case ALL -> true;
            case SINGLE -> y == activeLayerY;
            case BELOW_EQUAL -> y <= activeLayerY;
        };
    }

    public int getMinBlockY() { return minBlockY; }
    public int getMaxBlockY() { return maxBlockY; }
    public boolean hasBlockBounds() { return hasBlockBounds; }

    public long getSeed() { return seed; }
    public void rerollSeed(Level level) {
        if (!points.isEmpty()) pushUndoSnapshot("Acak Seed", null, 0L, false);
        this.seed = System.nanoTime() ^ (this.seed * 31L);
        markSessionDirty();
        recalculate(level);
    }

    public boolean isTruncated() { return truncated; }
    public long getStateVersion() { return stateVersion; }

    public List<BlockPos> getPoints() { return Collections.unmodifiableList(points); }

    public int getActivePointCount() {
        return mode.supportsMultiPoint() ? points.size() : Math.min(2, points.size());
    }

    public int getHiddenPointCount() {
        return Math.max(0, points.size() - getActivePointCount());
    }

    public List<BlockPos> getActivePoints() {
        int active = getActivePointCount();
        return Collections.unmodifiableList(points.subList(0, active));
    }

    private void trimToActivePoints() {
        if (!mode.supportsMultiPoint()) {
            while (points.size() > 2) {
                points.remove(points.size() - 1);
            }
        }
    }

    public int getSelectedPointIndex() {
        clampSelectedPointIndex();
        return selectedPointIndex;
    }

    public void setSelectedPointIndex(int index) {
        int active = getActivePointCount();
        if (active == 0) {
            this.selectedPointIndex = -1;
        } else {
            this.selectedPointIndex = Math.max(0, Math.min(active - 1, index));
        }
    }

    private void clampSelectedPointIndex() {
        int active = getActivePointCount();
        if (active == 0) {
            selectedPointIndex = -1;
        } else if (selectedPointIndex < 0 || selectedPointIndex >= active) {
            selectedPointIndex = active - 1;
        }
    }

    public Set<BlockPos> getCachedBlocks() { return Collections.unmodifiableSet(cachedBlocks); }
    public Map<Long, Integer> getLockedHeights() { return lockedHeights; }
    public List<RenderBlock> getCachedRenderBlocks() { return cachedRenderBlocks; }
    public List<RenderBlock> getCachedPreviewRenderBlocks() { return cachedPreviewRenderBlocks; }
    public BlockPos getCachedPreviewTarget() { return currentAimTarget; }
    public boolean isPreviewActive() { return lastPreviewActive; }
    public boolean isPreviewTruncated() { return lastPreviewActive && previewTruncated; }
    public boolean isPreviewSampled() { return lastPreviewActive && previewSampled; }
    public int getCachedVisibleCount() { return cachedVisibleCount; }

    public boolean isNearHologram(BlockPos pos) {
        if (!hasBlockBounds || pos == null) return false;
        return pos.getX() >= minBlockX - 2 && pos.getX() <= maxBlockX + 2
                && pos.getY() >= minBlockY - 2 && pos.getY() <= maxBlockY + 2
                && pos.getZ() >= minBlockZ - 2 && pos.getZ() <= maxBlockZ + 2;
    }

    /**
     * Queues a 3x3x3 O(1) priority check around an interacted block for the next few ticks,
     * ensuring instant Auto-Hide response even on 65,536-block megaprojects.
     */
    public void notifyInteractionNear(BlockPos pos) {
        if (lastPreviewActive) {
            previewRevision++;
        }
        if (!isNearHologram(pos) || cachedBlockArray.length == 0) return;
        if (pendingLocalChecks.size() >= MAX_PENDING_LOCAL_CHECKS) {
            Iterator<BlockPos> it = pendingLocalChecks.keySet().iterator();
            if (it.hasNext()) {
                it.next();
                it.remove();
            }
        }
        pendingLocalChecks.put(pos.immutable(), LOCAL_CHECK_TTL_TICKS);
    }

    private void bumpVisualVersion() {
        this.stateVersion++;
    }

    private void bumpGeometryVersion() {
        this.stateVersion++;
        this.previewRevision++;
    }

    private void markRenderCacheDirty() {
        this.renderCacheDirty = true;
    }

    private void markSessionDirty() {
        this.sessionDirty = true;
        this.autoSaveCooldownTicks = 40;
    }

    private void markSettingsDirty() {
        this.settingsDirty = true;
        this.autoSaveCooldownTicks = 40;
    }

    private void clearPreviewCache() {
        this.currentAimTarget = null;
        this.lastPreviewTarget = null;
        this.lastPreviewRevision = -1L;
        this.lastPreviewActive = false;
        this.previewTruncated = false;
        this.previewSampled = false;
        this.previewUpdateCooldownTicks = 0;
        this.cachedPreviewRenderBlocks = List.of();
    }

    /**
     * Block-type Smart Auto-Hide (build-height & chunk-safe):
     * - Compares Block type ONLY (ignores properties like snowy=true on grass_block, facing, lit, etc.).
     * - Positions outside world build height or in unloaded chunks are never hidden or recorded as air.
     * - Air / non-solid blocks (e.g. dug-out dirt waiting for gravel) stay VISIBLE.
     */
    public boolean shouldHideBlock(Level level, BlockPos pos) {
        if (!hidePlacedBlocks || level == null) {
            return false;
        }
        if (level.isOutsideBuildHeight(pos) || !level.isLoaded(pos)) {
            return false;
        }
        BlockState current = level.getBlockState(pos);
        if (!current.blocksMotion()) {
            return false;
        }
        Block currentBlock = current.getBlock();
        BlockSnapshot initial = initialStates.get(pos);
        if (initial == null) {
            initialStates.put(pos, new BlockSnapshot(currentBlock.getDescriptionId(), true, currentBlock));
            return false;
        }
        if (!initial.solid) {
            return true;
        }
        if (currentBlock == initial.cachedBlock) {
            return false;
        }
        if (currentBlock.getDescriptionId().equals(initial.blockKey)) {
            initial.cachedBlock = currentBlock;
            return false;
        }
        return true;
    }

    private void pushUndoSnapshot(String actionLabel, String groupKey, long coalesceMs, boolean captureInitialStates) {
        long now = System.currentTimeMillis();
        if (groupKey != null && groupKey.equals(lastUndoGroupKey)
                && (now - lastUndoTimeMs) <= coalesceMs && !undoHistory.isEmpty()) {
            lastUndoTimeMs = now;
            return;
        }
        lastUndoGroupKey = groupKey;
        lastUndoTimeMs = now;

        UndoSnapshot snap = new UndoSnapshot(actionLabel, this, captureInitialStates);
        undoHistory.addLast(snap);
        while (undoHistory.size() > MAX_UNDO_HISTORY) {
            undoHistory.removeFirst();
        }
        if (snap.initialStates != null) {
            int heavyCount = 0;
            for (UndoSnapshot u : undoHistory) {
                if (u.initialStates != null) heavyCount++;
            }
            if (heavyCount > MAX_HEAVY_UNDO_SNAPSHOTS) {
                for (UndoSnapshot u : undoHistory) {
                    if (u.initialStates != null) {
                        u.initialStates = null;
                        heavyCount--;
                        if (heavyCount <= MAX_HEAVY_UNDO_SNAPSHOTS) break;
                    }
                }
            }
        }
    }

    private void clearUndoHistory() {
        undoHistory.clear();
        lastUndoGroupKey = null;
        lastUndoTimeMs = 0L;
    }

    public boolean canUndo() {
        return !undoHistory.isEmpty();
    }

    public int getUndoCount() {
        return undoHistory.size();
    }

    public String getNextUndoLabel() {
        UndoSnapshot top = undoHistory.peekLast();
        return top != null ? top.actionLabel : "";
    }

    public String undoLastAction(Level level) {
        if (undoHistory.isEmpty()) return null;
        UndoSnapshot snap = undoHistory.removeLast();
        lastUndoGroupKey = null;
        lastUndoTimeMs = 0L;

        this.mode = snap.mode;
        this.width = snap.width;
        this.height = snap.height;
        this.curveOffset = snap.curveOffset;
        this.splineTension = snap.splineTension;
        this.naturalRoughness = snap.naturalRoughness;
        this.followTerrain = snap.followTerrain;
        this.caveMode = snap.caveMode;
        this.buildAboveGround = snap.buildAboveGround;
        this.filled = snap.filled;
        this.layerMode = snap.layerMode;
        this.activeLayerY = snap.activeLayerY;
        this.seed = snap.seed;

        this.points.clear();
        this.points.addAll(snap.points);
        this.selectedPointIndex = snap.selectedPointIndex;
        clampSelectedPointIndex();

        this.lockedHeights.clear();
        this.lockedHeights.putAll(snap.lockedHeights);

        if (snap.initialStates != null) {
            this.initialStates.clear();
            this.initialStates.putAll(snap.initialStates);
        }
        this.unloadedChunks.clear();

        markSessionDirty();
        recalculate(level);
        return snap.actionLabel;
    }

    public void setFirstPoint(BlockPos pos, Level level) {
        pushUndoSnapshot("Set Poin 1", null, 0L, !points.isEmpty());
        points.clear();
        lockedHeights.clear();
        initialStates.clear();
        unloadedChunks.clear();
        points.add(pos.immutable());
        selectedPointIndex = 0;
        activeLayerY = pos.getY();
        markSessionDirty();
        recalculate(level);
    }

    public void addPoint(BlockPos pos, Level level) {
        boolean trimming = !mode.supportsMultiPoint() && points.size() >= 2;
        pushUndoSnapshot("Tambah Poin", null, 0L, false);
        if (trimming) {
            trimToActivePoints();
            points.set(1, pos.immutable());
            selectedPointIndex = 1;
        } else {
            points.add(pos.immutable());
            selectedPointIndex = points.size() - 1;
        }
        markSessionDirty();
        recalculate(level);
    }

    public boolean nudgePoint(int index, int dx, int dy, int dz, Level level) {
        int activeCount = getActivePointCount();
        if (index < 0 || index >= activeCount) return false;
        if (dx == 0 && dy == 0 && dz == 0) return false;
        pushUndoSnapshot("Geser Poin " + (index + 1), "nudge_pt_" + index, 650L, false);
        trimToActivePoints();
        BlockPos oldPos = points.get(index);
        points.set(index, oldPos.offset(dx, dy, dz).immutable());
        markSessionDirty();
        recalculate(level);
        return true;
    }

    public boolean nudgeAllPoints(int dx, int dy, int dz, Level level) {
        if (points.isEmpty()) return false;
        if (dx == 0 && dy == 0 && dz == 0) return false;
        pushUndoSnapshot("Geser Semua", "nudge_all", 650L, true);
        trimToActivePoints();
        for (int i = 0; i < points.size(); i++) {
            points.set(i, points.get(i).offset(dx, dy, dz).immutable());
        }
        if (dy != 0) {
            activeLayerY = Math.max(-64, Math.min(320, activeLayerY + dy));
        }
        lockedHeights.clear();
        initialStates.clear();
        unloadedChunks.clear();
        markSessionDirty();
        recalculate(level);
        return true;
    }

    /**
     * Rotates all active points 90 degrees around Point 1 (origin).
     * Clockwise from top view: (rx, rz) -> (-rz, rx); Counter-clockwise: (rx, rz) -> (rz, -rx).
     */
    public boolean rotatePoints90(boolean clockwise, Level level) {
        if (getActivePointCount() < 2) return false;
        pushUndoSnapshot(clockwise ? "Putar 90° CW" : "Putar 90° CCW", null, 0L, true);
        trimToActivePoints();
        BlockPos pivot = points.get(0);
        int px = pivot.getX();
        int pz = pivot.getZ();
        for (int i = 1; i < points.size(); i++) {
            BlockPos p = points.get(i);
            int rx = p.getX() - px;
            int rz = p.getZ() - pz;
            int nx = clockwise ? (px - rz) : (px + rz);
            int nz = clockwise ? (pz + rx) : (pz - rx);
            points.set(i, new BlockPos(nx, p.getY(), nz));
        }
        lockedHeights.clear();
        initialStates.clear();
        unloadedChunks.clear();
        markSessionDirty();
        recalculate(level);
        return true;
    }

    public void clearPoints() {
        if (!points.isEmpty()) {
            pushUndoSnapshot("Hapus Semua", null, 0L, true);
        }
        clearPointsInternal(true);
    }

    private void clearPointsInternal(boolean markDirty) {
        points.clear();
        selectedPointIndex = -1;
        cachedBlocks.clear();
        initialStates.clear();
        lockedHeights.clear();
        unloadedChunks.clear();
        blockIndexMap.clear();
        pendingLocalChecks.clear();
        cachedBlockArray = new BlockPos[0];
        cachedSignatures = new byte[0];
        cachedRenderSlots = new RenderBlock[0];
        cachedRenderBlocks = List.of();
        cachedVisibleSet = new HashSet<>();
        cachedVisibleCount = 0;
        hasBlockBounds = false;
        scanCursor = 0;
        truncated = false;
        clearPreviewCache();
        markRenderCacheDirty();
        bumpGeometryVersion();
        if (markDirty) {
            markSessionDirty();
        }
    }

    /**
     * Explicitly rescans terrain heights and initial block states from scratch
     * (useful after intentionally terraforming/flattening an area).
     */
    public void refreshTerrain(Level level) {
        if (!points.isEmpty()) {
            pushUndoSnapshot("Refresh Kontur", null, 0L, true);
        }
        lockedHeights.clear();
        initialStates.clear();
        unloadedChunks.clear();
        markSessionDirty();
        recalculate(level);
    }

    public void recalculate(Level level) {
        cachedBlocks.clear();
        unloadedChunks.clear();
        blockIndexMap.clear();
        pendingLocalChecks.clear();
        truncated = false;
        hasBlockBounds = false;
        bumpGeometryVersion();
        clearPreviewCache();

        if (points.size() < 2) {
            cachedBlockArray = new BlockPos[0];
            cachedSignatures = new byte[0];
            cachedRenderSlots = new RenderBlock[0];
            cachedRenderBlocks = List.of();
            cachedVisibleSet = new HashSet<>();
            cachedVisibleCount = 0;
            renderCacheDirty = false;
            scanCursor = 0;
            return;
        }

        ShapeCalculator.ComputeResult res = ShapeCalculator.compute(this, points, level, true);
        cachedBlocks.addAll(res.blocks());
        truncated = res.truncated();
        unloadedChunks.addAll(res.unloadedChunks());

        if (!cachedBlocks.isEmpty()) {
            int mnX = Integer.MAX_VALUE, mxX = Integer.MIN_VALUE;
            int mnY = Integer.MAX_VALUE, mxY = Integer.MIN_VALUE;
            int mnZ = Integer.MAX_VALUE, mxZ = Integer.MIN_VALUE;

            for (BlockPos pos : cachedBlocks) {
                int x = pos.getX(), y = pos.getY(), z = pos.getZ();
                if (x < mnX) mnX = x;
                if (x > mxX) mxX = x;
                if (y < mnY) mnY = y;
                if (y > mxY) mxY = y;
                if (z < mnZ) mnZ = z;
                if (z > mxZ) mxZ = z;

                if (level != null && !level.isOutsideBuildHeight(pos)) {
                    if (level.isLoaded(pos)) {
                        if (!initialStates.containsKey(pos)) {
                            BlockState bs = level.getBlockState(pos);
                            Block blk = bs.getBlock();
                            initialStates.put(pos, new BlockSnapshot(blk.getDescriptionId(), bs.blocksMotion(), blk));
                        }
                    } else {
                        unloadedChunks.add(ShapeCalculator.packXZ(x >> 4, z >> 4));
                    }
                }
            }
            minBlockX = mnX; maxBlockX = mxX;
            minBlockY = mnY; maxBlockY = mxY;
            minBlockZ = mnZ; maxBlockZ = mxZ;
            hasBlockBounds = true;

            if (activeLayerY < minBlockY || activeLayerY > maxBlockY) {
                activeLayerY = minBlockY;
            }
        }

        // Keep initialStates intact across normal width/slider/point tweaks so Smart Auto-Hide never resets built progress;
        // only prune distant non-active entries when exceeding generous memory bounds.
        pruneInitialStatesIfNeeded();

        cachedBlockArray = cachedBlocks.toArray(new BlockPos[0]);
        cachedSignatures = new byte[cachedBlockArray.length];
        cachedRenderSlots = new RenderBlock[cachedBlockArray.length];
        for (int i = 0; i < cachedBlockArray.length; i++) {
            blockIndexMap.put(cachedBlockArray[i], i);
        }
        scanCursor = 0;
        chunkRecheckCooldown = 10;
        if (level != null) {
            rebuildRenderCacheFull(level);
            renderCacheDirty = false;
        } else {
            markRenderCacheDirty();
        }
    }

    /**
     * Handles switching worlds, servers, or dimensions (e.g. Overworld <-> Nether):
     * saves the previous world+dimension session and restores the destination's session
     * WITHOUT overwriting global display preferences (color, opacity, render distance, Auto-Hide, Live Preview).
     */
    private void pruneInitialStatesIfNeeded() {
        int softThreshold = Math.min(INITIAL_STATES_HARD_CAP,
                Math.max(INITIAL_STATES_MIN_PRUNE_THRESHOLD, cachedBlocks.size() * 2));
        if (initialStates.size() <= softThreshold) {
            return;
        }
        if (hasBlockBounds) {
            int keepMinX = minBlockX - INITIAL_STATES_KEEP_MARGIN;
            int keepMaxX = maxBlockX + INITIAL_STATES_KEEP_MARGIN;
            int keepMinY = minBlockY - INITIAL_STATES_KEEP_MARGIN;
            int keepMaxY = maxBlockY + INITIAL_STATES_KEEP_MARGIN;
            int keepMinZ = minBlockZ - INITIAL_STATES_KEEP_MARGIN;
            int keepMaxZ = maxBlockZ + INITIAL_STATES_KEEP_MARGIN;
            initialStates.keySet().removeIf(pos ->
                    !cachedBlocks.contains(pos) && (
                            pos.getX() < keepMinX || pos.getX() > keepMaxX
                                    || pos.getY() < keepMinY || pos.getY() > keepMaxY
                                    || pos.getZ() < keepMinZ || pos.getZ() > keepMaxZ));
        }
        if (initialStates.size() > INITIAL_STATES_HARD_CAP) {
            initialStates.keySet().retainAll(cachedBlocks);
        }
    }

    public void onWorldOrDimensionChanged(String newWorldDimKey, Level newLevel) {
        if (activeWorldDimKey != null) {
            saveSession(activeWorldDimKey);
        }
        if (settingsDirty) {
            saveGlobalSettings();
        }
        activeWorldDimKey = newWorldDimKey;
        sessionDirty = false;
        autoSaveCooldownTicks = 0;
        clearUndoHistory();

        if (newWorldDimKey == null || newLevel == null) {
            clearPointsInternal(false);
            return;
        }

        if (!loadSession(newWorldDimKey, newLevel)) {
            this.layerMode = LayerMode.ALL;
            clearPointsInternal(false);
        }
    }

    /**
     * Called once per client tick:
     * 1. Flushes debounced auto-saves to disk.
     * 2. Auto-recalculates when previously unloaded chunks finish loading (throttled & build-height safe).
     * 3. Checks interacted 3x3x3 neighborhoods immediately + scans background budget; updates ONLY changed RenderBlock slots.
     */
    public void tick(Level level, BlockPos crosshairPos) {
        if (autoSaveCooldownTicks > 0) {
            autoSaveCooldownTicks--;
            if (autoSaveCooldownTicks == 0) {
                flushAutoSave();
            }
        }

        if (!enabled || level == null || cachedBlockArray.length == 0) {
            return;
        }

        // Throttled check if any tracked unloaded chunk is now loaded
        if (!unloadedChunks.isEmpty()) {
            if (chunkRecheckCooldown <= 0) {
                chunkRecheckCooldown = 15;
                boolean anyLoaded = false;
                int safeY = level.isOutsideBuildHeight(64) ? 0 : 64;
                BlockPos.MutableBlockPos probe = new BlockPos.MutableBlockPos();
                for (long chunkKey : unloadedChunks) {
                    int cx = ShapeCalculator.unpackX(chunkKey);
                    int cz = ShapeCalculator.unpackZ(chunkKey);
                    probe.set(cx << 4, safeY, cz << 4);
                    if (level.isLoaded(probe)) {
                        anyLoaded = true;
                        break;
                    }
                }
                if (anyLoaded) {
                    markSessionDirty();
                    recalculate(level);
                    return;
                }
            } else {
                chunkRecheckCooldown--;
            }
        }

        if (renderCacheDirty) {
            rebuildRenderCacheFull(level);
            renderCacheDirty = false;
            pendingLocalChecks.clear();
            return;
        }

        BlockPos.MutableBlockPos probe = new BlockPos.MutableBlockPos();
        BlockPos.MutableBlockPos nb = new BlockPos.MutableBlockPos();
        List<Integer> changedIndices = null;

        // Phase A1: Always-active O(1) 3x3x3 check around player's crosshair block
        // Guarantees 1-tick detection when finishing long survival mining (e.g. deepslate/obsidian) even on 65k blocks
        if (crosshairPos != null && isNearHologram(crosshairPos)) {
            changedIndices = scanNeighborhood3x3x3(level, crosshairPos, probe, nb, changedIndices);
        }

        // Phase A2: Priority check around recently clicked/placed blocks (covers quick camera flicks & server ping)
        if (!pendingLocalChecks.isEmpty()) {
            Iterator<Map.Entry<BlockPos, Integer>> it = pendingLocalChecks.entrySet().iterator();
            while (it.hasNext()) {
                Map.Entry<BlockPos, Integer> entry = it.next();
                BlockPos center = entry.getKey();
                int ttl = entry.getValue() - 1;
                if (ttl <= 0) {
                    it.remove();
                } else {
                    entry.setValue(ttl);
                }
                changedIndices = scanNeighborhood3x3x3(level, center, probe, nb, changedIndices);
            }
        }

        // Phase B: Background incremental scan for remote/non-player block changes
        int total = cachedBlockArray.length;
        int budget = Math.min(total, SCAN_BUDGET_PER_TICK);
        for (int s = 0; s < budget; s++) {
            int idx = scanCursor;
            scanCursor++;
            if (scanCursor >= total) scanCursor = 0;

            byte sig = computeBlockSignature(level, cachedBlockArray[idx], nb);
            if (sig != cachedSignatures[idx]) {
                cachedSignatures[idx] = sig;
                if (changedIndices == null) changedIndices = new ArrayList<>();
                changedIndices.add(idx);
            }
        }

        // Phase C: O(k) incremental slot refresh (zero world queries on unchanged blocks!)
        if (changedIndices != null) {
            applyIncrementalRenderUpdates(changedIndices, probe);
        }
    }

    private List<Integer> scanNeighborhood3x3x3(Level level, BlockPos center,
                                                BlockPos.MutableBlockPos probe,
                                                BlockPos.MutableBlockPos nb,
                                                List<Integer> changedIndices) {
        int cx = center.getX(), cy = center.getY(), cz = center.getZ();
        for (int dx = -1; dx <= 1; dx++) {
            for (int dy = -1; dy <= 1; dy++) {
                for (int dz = -1; dz <= 1; dz++) {
                    probe.set(cx + dx, cy + dy, cz + dz);
                    Integer idx = blockIndexMap.get(probe);
                    if (idx != null) {
                        int i = idx;
                        byte sig = computeBlockSignature(level, cachedBlockArray[i], nb);
                        if (sig != cachedSignatures[i]) {
                            cachedSignatures[i] = sig;
                            if (changedIndices == null) changedIndices = new ArrayList<>();
                            changedIndices.add(i);
                        }
                    }
                }
            }
        }
        return changedIndices;
    }

    private void applyIncrementalRenderUpdates(List<Integer> changedIndices, BlockPos.MutableBlockPos nb) {
        Set<Integer> toRefresh = new HashSet<>(changedIndices.size() * 7);

        // 1. Update visible set first so neighbor face masks are accurate
        for (int idx : changedIndices) {
            BlockPos pos = cachedBlockArray[idx];
            boolean nowVisible = (cachedSignatures[idx] & 1) != 0;
            boolean wasVisible = cachedVisibleSet.contains(pos);
            if (nowVisible && !wasVisible) {
                cachedVisibleSet.add(pos);
            } else if (!nowVisible && wasVisible) {
                cachedVisibleSet.remove(pos);
            }
            toRefresh.add(idx);

            // If visibility toggled, adjacent hologram blocks need updated neighbor/face masks
            if (nowVisible != wasVisible) {
                int x = pos.getX(), y = pos.getY(), z = pos.getZ();
                addIfPresent(toRefresh, nb.set(x, y + 1, z));
                addIfPresent(toRefresh, nb.set(x, y - 1, z));
                addIfPresent(toRefresh, nb.set(x, y, z - 1));
                addIfPresent(toRefresh, nb.set(x, y, z + 1));
                addIfPresent(toRefresh, nb.set(x - 1, y, z));
                addIfPresent(toRefresh, nb.set(x + 1, y, z));
            }
        }

        // 2. Recompute only the affected RenderBlock slots (no level queries!)
        for (int idx : toRefresh) {
            byte sig = cachedSignatures[idx];
            if ((sig & 1) == 0) {
                cachedRenderSlots[idx] = null;
            } else {
                cachedRenderSlots[idx] = buildRenderBlockFromSignature(
                        cachedBlockArray[idx], sig, cachedVisibleSet, Set.of(), nb);
            }
        }

        // 3. Compact non-null slots into the dense render list
        cachedVisibleCount = cachedVisibleSet.size();
        List<RenderBlock> dense = new ArrayList<>(cachedVisibleCount);
        for (RenderBlock rb : cachedRenderSlots) {
            if (rb != null) {
                dense.add(rb);
            }
        }
        cachedRenderBlocks = dense;
        previewRevision++;
    }

    private void addIfPresent(Set<Integer> target, BlockPos.MutableBlockPos probe) {
        Integer idx = blockIndexMap.get(probe);
        if (idx != null) {
            target.add(idx);
        }
    }

    public void flushAutoSave() {
        if (settingsDirty) {
            saveGlobalSettings();
            settingsDirty = false;
        }
        if (sessionDirty && activeWorldDimKey != null) {
            saveSession(activeWorldDimKey);
            sessionDirty = false;
        }
    }

    private byte computeBlockSignature(Level level, BlockPos pos, BlockPos.MutableBlockPos nb) {
        if (!isInVisibleLayer(pos.getY())) {
            return 0;
        }
        if (shouldHideBlock(level, pos)) {
            return 0;
        }
        int sig = 1; // bit 0: visible
        boolean loaded = !level.isOutsideBuildHeight(pos) && level.isLoaded(pos);
        boolean inAir = !loaded || !level.getBlockState(pos).blocksMotion();
        if (inAir) {
            sig |= 2; // bit 1: inAir
        } else {
            int x = pos.getX(), y = pos.getY(), z = pos.getZ();
            if (isSolidNeighbor(level, nb, x, y - 1, z)) sig |= 4;
            if (isSolidNeighbor(level, nb, x, y, z - 1)) sig |= 8;
            if (isSolidNeighbor(level, nb, x, y, z + 1)) sig |= 16;
            if (isSolidNeighbor(level, nb, x - 1, y, z)) sig |= 32;
            if (isSolidNeighbor(level, nb, x + 1, y, z)) sig |= 64;
        }
        return (byte) sig;
    }

    private static boolean isSolidNeighbor(Level level, BlockPos.MutableBlockPos nb, int x, int y, int z) {
        if (level.isOutsideBuildHeight(y)) return false;
        nb.set(x, y, z);
        return level.isLoaded(nb) && level.getBlockState(nb).blocksMotion();
    }

    private static RenderBlock buildRenderBlockFromSignature(BlockPos pos, byte sig,
                                                             Set<BlockPos> group,
                                                             Set<BlockPos> extraNeighbors,
                                                             BlockPos.MutableBlockPos nb) {
        int x = pos.getX(), y = pos.getY(), z = pos.getZ();
        boolean inAir = (sig & 2) != 0;
        boolean solidDown = (sig & 4) != 0;
        boolean solidNorth = (sig & 8) != 0;
        boolean solidSouth = (sig & 16) != 0;
        boolean solidWest = (sig & 32) != 0;
        boolean solidEast = (sig & 64) != 0;

        nb.set(x, y + 1, z);
        boolean hasUp = group.contains(nb);
        boolean occUp = hasUp || (!extraNeighbors.isEmpty() && extraNeighbors.contains(nb));

        nb.set(x, y - 1, z);
        boolean hasDown = group.contains(nb);
        boolean occDown = hasDown || (!extraNeighbors.isEmpty() && extraNeighbors.contains(nb));

        nb.set(x, y, z - 1);
        boolean hasNorth = group.contains(nb);
        boolean occNorth = hasNorth || (!extraNeighbors.isEmpty() && extraNeighbors.contains(nb));

        nb.set(x, y, z + 1);
        boolean hasSouth = group.contains(nb);
        boolean occSouth = hasSouth || (!extraNeighbors.isEmpty() && extraNeighbors.contains(nb));

        nb.set(x - 1, y, z);
        boolean hasWest = group.contains(nb);
        boolean occWest = hasWest || (!extraNeighbors.isEmpty() && extraNeighbors.contains(nb));

        nb.set(x + 1, y, z);
        boolean hasEast = group.contains(nb);
        boolean occEast = hasEast || (!extraNeighbors.isEmpty() && extraNeighbors.contains(nb));

        int faceMask = 0;
        if (!occUp) faceMask |= FACE_UP;
        if (!occDown && !solidDown) faceMask |= FACE_DOWN;
        if (!occNorth && !solidNorth) faceMask |= FACE_NORTH;
        if (!occSouth && !solidSouth) faceMask |= FACE_SOUTH;
        if (!occWest && !solidWest) faceMask |= FACE_WEST;
        if (!occEast && !solidEast) faceMask |= FACE_EAST;

        int neighborMask = 0;
        if (hasUp) neighborMask |= FACE_UP;
        if (hasDown) neighborMask |= FACE_DOWN;
        if (hasNorth) neighborMask |= FACE_NORTH;
        if (hasSouth) neighborMask |= FACE_SOUTH;
        if (hasWest) neighborMask |= FACE_WEST;
        if (hasEast) neighborMask |= FACE_EAST;

        int exposedMask = 0;
        if (!inAir) {
            if (!hasNorth && !solidNorth) exposedMask |= EXP_NORTH;
            if (!hasSouth && !solidSouth) exposedMask |= EXP_SOUTH;
            if (!hasWest && !solidWest) exposedMask |= EXP_WEST;
            if (!hasEast && !solidEast) exposedMask |= EXP_EAST;
        }

        return new RenderBlock(x, y, z, inAir, faceMask, neighborMask, exposedMask);
    }

    private void rebuildRenderCacheFull(Level level) {
        if (level == null || cachedBlockArray.length == 0) {
            cachedRenderSlots = new RenderBlock[0];
            cachedRenderBlocks = List.of();
            cachedVisibleSet = new HashSet<>();
            cachedVisibleCount = 0;
            return;
        }

        BlockPos.MutableBlockPos nb = new BlockPos.MutableBlockPos();
        Set<BlockPos> visible = new HashSet<>(cachedBlockArray.length);
        for (int i = 0; i < cachedBlockArray.length; i++) {
            BlockPos pos = cachedBlockArray[i];
            byte sig = computeBlockSignature(level, pos, nb);
            cachedSignatures[i] = sig;
            if ((sig & 1) != 0) {
                visible.add(pos);
            }
        }

        cachedVisibleSet = visible;
        cachedVisibleCount = visible.size();
        List<RenderBlock> dense = new ArrayList<>(cachedVisibleCount);
        for (int i = 0; i < cachedBlockArray.length; i++) {
            byte sig = cachedSignatures[i];
            if ((sig & 1) == 0) {
                cachedRenderSlots[i] = null;
            } else {
                RenderBlock rb = buildRenderBlockFromSignature(cachedBlockArray[i], sig, visible, Set.of(), nb);
                cachedRenderSlots[i] = rb;
                dense.add(rb);
            }
        }
        cachedRenderBlocks = dense;
        previewRevision++;
    }

    private List<RenderBlock> buildPreviewRenderBlocks(Level level, Set<BlockPos> group, Set<BlockPos> extraNeighbors) {
        if (group.isEmpty()) return List.of();
        List<RenderBlock> list = new ArrayList<>(group.size());
        BlockPos.MutableBlockPos nb = new BlockPos.MutableBlockPos();
        for (BlockPos pos : group) {
            int sig = 1;
            boolean loaded = !level.isOutsideBuildHeight(pos) && level.isLoaded(pos);
            boolean inAir = !loaded || !level.getBlockState(pos).blocksMotion();
            if (inAir) {
                sig |= 2;
            } else {
                int x = pos.getX(), y = pos.getY(), z = pos.getZ();
                if (isSolidNeighbor(level, nb, x, y - 1, z)) sig |= 4;
                if (isSolidNeighbor(level, nb, x, y, z - 1)) sig |= 8;
                if (isSolidNeighbor(level, nb, x, y, z + 1)) sig |= 16;
                if (isSolidNeighbor(level, nb, x - 1, y, z)) sig |= 32;
                if (isSolidNeighbor(level, nb, x + 1, y, z)) sig |= 64;
            }
            list.add(buildRenderBlockFromSignature(pos, (byte) sig, group, extraNeighbors, nb));
        }
        return list;
    }

    /**
     * Updates Live Preview on the client tick thread using lightweight preview caps and adaptive cooldown:
     * - currentAimTarget updates every tick at zero cost so the crosshair box tracks aim with 0 latency.
     * - Heavy preview mesh recomputation is adaptively throttled (2-3 ticks) while sweeping large shapes or flying,
     *   while geometry/block changes (previewRevision) still refresh immediately.
     */
    public void updatePreviewOnTick(BlockPos hoveredTarget, boolean isAirFallback, Level level) {
        if (!enabled || !livePreview || hoveredTarget == null || level == null) {
            if (lastPreviewActive || currentAimTarget != null) clearPreviewCache();
            return;
        }

        currentAimTarget = hoveredTarget.immutable();

        if (points.isEmpty()) {
            lastPreviewTarget = null;
            lastPreviewActive = false;
            previewTruncated = false;
            previewSampled = false;
            previewUpdateCooldownTicks = 0;
            cachedPreviewRenderBlocks = List.of();
            return;
        }

        if (hoveredTarget.equals(lastPreviewTarget) && previewRevision == lastPreviewRevision && lastPreviewActive) {
            if (previewUpdateCooldownTicks > 0) {
                previewUpdateCooldownTicks--;
            }
            return;
        }

        if (previewRevision == lastPreviewRevision && previewUpdateCooldownTicks > 0) {
            previewUpdateCooldownTicks--;
            return;
        }

        List<BlockPos> previewPts = new ArrayList<>(getActivePoints());
        if (!mode.supportsMultiPoint() && previewPts.size() >= 2) {
            previewPts.set(1, hoveredTarget);
        } else {
            previewPts.add(hoveredTarget);
        }

        int computedBlocks = 0;
        if (previewPts.size() >= 2) {
            ShapeCalculator.ComputeResult res = ShapeCalculator.computePreview(this, previewPts, level);
            computedBlocks = res.blocks().size();
            previewTruncated = res.truncated();
            previewSampled = res.sampled();
            Set<BlockPos> previewOnly = new HashSet<>(computedBlocks);
            for (BlockPos pos : res.blocks()) {
                if (!cachedVisibleSet.contains(pos) && isInVisibleLayer(pos.getY())) {
                    previewOnly.add(pos);
                }
            }
            cachedPreviewRenderBlocks = buildPreviewRenderBlocks(level, previewOnly, cachedVisibleSet);
        } else {
            previewTruncated = false;
            previewSampled = false;
            cachedPreviewRenderBlocks = List.of();
        }
        lastPreviewTarget = currentAimTarget;
        lastPreviewRevision = previewRevision;
        lastPreviewActive = true;

        if (previewTruncated || previewSampled || computedBlocks > 2048 || isAirFallback) {
            previewUpdateCooldownTicks = 3;
        } else if (computedBlocks > 512) {
            previewUpdateCooldownTicks = 2;
        } else {
            previewUpdateCooldownTicks = 0;
        }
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
        String cleaned = raw.trim().replaceAll("[^a-zA-Z0-9_ -]", "").replace(' ', '_');
        if (cleaned.length() > 24) {
            cleaned = cleaned.substring(0, 24);
        }
        return cleaned;
    }

    public static String sanitizeSessionKey(String raw) {
        if (raw == null || raw.isBlank()) return "default";
        String cleaned = raw.trim().replaceAll("[^a-zA-Z0-9_-]", "_");
        if (cleaned.length() > 48) {
            cleaned = cleaned.substring(0, 48);
        }
        String hash = Integer.toHexString(raw.hashCode());
        return (cleaned.isEmpty() ? "world" : cleaned) + "_" + hash;
    }

    private static String sanitizeSessionKeyV73(String raw) {
        if (raw == null) return "default";
        String cleaned = raw.trim().replaceAll("[^a-zA-Z0-9_-]", "_");
        if (cleaned.length() > 64) {
            cleaned = cleaned.substring(0, 48) + "_" + Integer.toHexString(raw.hashCode());
        }
        return cleaned.isEmpty() ? "default" : cleaned;
    }

    private static void writeStringAtomic(Path target, String content) throws IOException {
        Path parent = target.getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }
        Path tmp = target.resolveSibling(target.getFileName().toString() + ".tmp");
        try {
            Files.writeString(tmp, content);
            try {
                Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException | RuntimeException e) {
            try { Files.deleteIfExists(tmp); } catch (IOException ignored) {}
            throw e;
        }
    }

    private static void quarantineCorruptFile(Path file) {
        if (file == null || !Files.exists(file)) return;
        try {
            Path bak = file.resolveSibling(file.getFileName().toString() + ".bak");
            Files.move(file, bak, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException | RuntimeException ignored) {}
    }

    private Path getConfigRoot() {
        return FabricLoader.getInstance().getConfigDir().resolve("pathgenerator");
    }

    private Path getPresetsDir() {
        return getConfigRoot().resolve("presets");
    }

    private Path getSessionsDir() {
        return getConfigRoot().resolve("sessions");
    }

    private Path getSettingsFile() {
        return getConfigRoot().resolve("settings.json");
    }

    private Path getLegacyPresetFile() {
        return getConfigRoot().resolve("preset.json");
    }

    private void migrateLegacyPresetIfNeeded() {
        Path legacy = getLegacyPresetFile();
        if (!Files.exists(legacy)) return;
        Path dir = getPresetsDir();
        try {
            Files.createDirectories(dir);
            Path target = dir.resolve("default.json");
            if (!Files.exists(target)) {
                Files.move(legacy, target);
            } else {
                // default.json already exists; retire legacy preset.json so deleting default.json won't resurrect it
                Path migrated = legacy.resolveSibling("preset.json.migrated");
                Files.move(legacy, migrated, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException | RuntimeException ignored) {}
    }

    public String generateNextPresetName() {
        Set<String> existing = new HashSet<>();
        for (PresetInfo info : listPresets()) {
            existing.add(info.name().toLowerCase());
        }
        int num = 1;
        while (existing.contains("preset_" + num)) {
            num++;
        }
        return "preset_" + num;
    }

    public void loadGlobalSettings() {
        Path file = getSettingsFile();
        try {
            if (!Files.exists(file)) return;
            GlobalSettings data = GSON.fromJson(Files.readString(file), GlobalSettings.class);
            if (data == null) {
                quarantineCorruptFile(file);
                return;
            }
            this.enabled = data.enabled;
            this.mode = ShapeMode.fromString(data.mode);
            if (data.color != null) {
                try { this.color = HologramColor.valueOf(data.color); } catch (IllegalArgumentException ignored) {}
            }
            this.width = Math.max(1, Math.min(MAX_WIDTH, data.width > 0 ? data.width : 3));
            this.height = Math.max(1, Math.min(MAX_HEIGHT, data.height > 0 ? data.height : 1));
            this.curveOffset = Math.max(MIN_CURVE_OFFSET, Math.min(MAX_CURVE_OFFSET, data.curveOffset));
            this.splineTension = Math.max(0, Math.min(100, data.splineTension));
            this.naturalRoughness = Math.max(0, Math.min(100, data.naturalRoughness));
            this.followTerrain = data.followTerrain;
            this.caveMode = data.caveMode;
            this.buildAboveGround = data.buildAboveGround;
            this.filled = data.filled;
            this.hidePlacedBlocks = data.hidePlacedBlocks;
            this.livePreview = data.livePreview;
            this.opacity = Math.max(MIN_OPACITY, Math.min(MAX_OPACITY, data.opacity > 0 ? data.opacity : 40));
            this.renderDistance = Math.max(MIN_RENDER_DIST, Math.min(MAX_RENDER_DIST, data.renderDistance > 0 ? data.renderDistance : 128));
            this.hudPosition = HudPosition.fromString(data.hudPosition);
            this.settingsDirty = false;
        } catch (IOException | RuntimeException e) {
            quarantineCorruptFile(file);
        }
    }

    public void saveGlobalSettings() {
        try {
            Path file = getSettingsFile();
            GlobalSettings data = new GlobalSettings();
            data.enabled = enabled;
            data.mode = mode.name();
            data.color = color.name();
            data.width = width;
            data.height = height;
            data.curveOffset = curveOffset;
            data.splineTension = splineTension;
            data.naturalRoughness = naturalRoughness;
            data.followTerrain = followTerrain;
            data.caveMode = caveMode;
            data.buildAboveGround = buildAboveGround;
            data.filled = filled;
            data.hidePlacedBlocks = hidePlacedBlocks;
            data.livePreview = livePreview;
            data.opacity = opacity;
            data.renderDistance = renderDistance;
            data.hudPosition = hudPosition.name();
            writeStringAtomic(file, GSON.toJson(data));
            this.settingsDirty = false;
        } catch (IOException | RuntimeException ignored) {}
    }

    private void saveSession(String worldDimKey) {
        if (worldDimKey == null || worldDimKey.isEmpty()) return;
        try {
            Path dir = getSessionsDir();
            Path file = dir.resolve(sanitizeSessionKey(worldDimKey) + ".json");
            if (points.isEmpty()) {
                Files.deleteIfExists(file);
                return;
            }
            writeStringAtomic(file, GSON.toJson(buildProjectData()));
        } catch (IOException | RuntimeException ignored) {}
    }

    private boolean loadSession(String worldDimKey, Level level) {
        if (worldDimKey == null || worldDimKey.isEmpty()) return false;
        try {
            Path dir = getSessionsDir();
            Path file = dir.resolve(sanitizeSessionKey(worldDimKey) + ".json");
            Path old = dir.resolve(sanitizeSessionKeyV73(worldDimKey) + ".json");
            if (!Files.exists(file) && !old.equals(file) && Files.exists(old)) {
                try {
                    Files.move(old, file, StandardCopyOption.REPLACE_EXISTING);
                } catch (IOException | RuntimeException ignored) {}
            }
            if (!Files.exists(file)) return false;
            boolean ok = applyProjectFile(file, level, null, false, null);
            if (!ok) {
                quarantineCorruptFile(file);
            }
            return ok;
        } catch (RuntimeException e) {
            return false;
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
                String modeName = "Rusak";
                int ptCount = 0;
                try {
                    ProjectData data = GSON.fromJson(Files.readString(file), ProjectData.class);
                    if (data != null) {
                        modeName = ShapeMode.fromString(data.mode).getDisplayName();
                        ptCount = data.points != null ? data.points.size() : 0;
                    }
                } catch (IOException | RuntimeException ignored) {}
                list.add(new PresetInfo(name, modeName, ptCount));
            }
        } catch (IOException | RuntimeException ignored) {}
        return list;
    }

    public boolean savePreset(String rawName) {
        String name = sanitizePresetName(rawName);
        if (name.isEmpty() || points.isEmpty()) return false;
        try {
            Path dir = getPresetsDir();
            Path file = dir.resolve(name + ".json");
            writeStringAtomic(file, GSON.toJson(buildProjectData()));
            return true;
        } catch (IOException | RuntimeException e) {
            return false;
        }
    }

    public boolean loadPreset(String rawName, Level level) {
        return loadPresetAt(rawName, null, level);
    }

    /**
     * Loads a named preset. When anchorPos != null ("Muat di sini"), translates all points
     * relative to Point 1 onto anchorPos and rescans terrain heights & Auto-Hide freshly.
     */
    public boolean loadPresetAt(String rawName, BlockPos anchorPos, Level level) {
        migrateLegacyPresetIfNeeded();
        String name = sanitizePresetName(rawName);
        if (name.isEmpty()) return false;
        Path file = getPresetsDir().resolve(name + ".json");
        if (!Files.exists(file)) return false;
        String label = anchorPos != null ? ("Muat di Sini '" + name + "'") : ("Muat Preset '" + name + "'");
        boolean ok = applyProjectFile(file, level, anchorPos, true, label);
        if (ok) {
            markSessionDirty();
        }
        return ok;
    }

    /**
     * Serializes ONLY hologram geometry & progress (never global visual prefs like color/opacity/renderDistance).
     */
    private ProjectData buildProjectData() {
        ProjectData data = new ProjectData();
        data.mode = mode.name();
        data.width = width;
        data.height = height;
        data.curveOffset = curveOffset;
        data.splineTension = splineTension;
        data.naturalRoughness = naturalRoughness;
        data.followTerrain = followTerrain;
        data.caveMode = caveMode;
        data.buildAboveGround = buildAboveGround;
        data.filled = filled;
        data.layerMode = layerMode.name();
        data.activeLayerY = activeLayerY;
        data.seed = seed;
        data.points = new ArrayList<>();
        for (BlockPos p : getActivePoints()) {
            data.points.add(new int[]{p.getX(), p.getY(), p.getZ()});
        }
        data.lockedHeights = new HashMap<>();
        for (Map.Entry<Long, Integer> e : lockedHeights.entrySet()) {
            int x = ShapeCalculator.unpackX(e.getKey());
            int z = ShapeCalculator.unpackZ(e.getKey());
            data.lockedHeights.put(x + "," + z, e.getValue());
        }
        data.initialStates = new HashMap<>();
        for (BlockPos pos : cachedBlocks) {
            BlockSnapshot snap = initialStates.get(pos);
            if (snap != null) {
                String coordKey = pos.getX() + "," + pos.getY() + "," + pos.getZ();
                data.initialStates.put(coordKey, (snap.solid ? "1|" : "0|") + snap.blockKey);
            }
        }
        return data;
    }

    /**
     * Loads ONLY hologram geometry & progress; global display preferences stay untouched from settings.json.
     */
    private boolean applyProjectFile(Path file, Level level, BlockPos relativeAnchor,
                                     boolean recordUndo, String undoLabel) {
        try {
            ProjectData data = GSON.fromJson(Files.readString(file), ProjectData.class);
            if (data == null) return false;

            List<BlockPos> parsedPoints = new ArrayList<>();
            if (data.points != null) {
                for (int[] coords : data.points) {
                    if (coords != null && coords.length == 3) {
                        parsedPoints.add(new BlockPos(coords[0], coords[1], coords[2]));
                    }
                }
            }

            if (recordUndo) {
                pushUndoSnapshot(undoLabel != null ? undoLabel : "Muat Preset", null, 0L, !this.points.isEmpty());
            }

            int offX = 0, offY = 0, offZ = 0;
            boolean relocated = (relativeAnchor != null && !parsedPoints.isEmpty());
            if (relocated) {
                BlockPos origin = parsedPoints.get(0);
                offX = relativeAnchor.getX() - origin.getX();
                offY = relativeAnchor.getY() - origin.getY();
                offZ = relativeAnchor.getZ() - origin.getZ();
            }

            this.mode = ShapeMode.fromString(data.mode);
            this.width = Math.max(1, Math.min(MAX_WIDTH, data.width > 0 ? data.width : 3));
            this.height = Math.max(1, Math.min(MAX_HEIGHT, data.height > 0 ? data.height : 1));
            this.curveOffset = Math.max(MIN_CURVE_OFFSET, Math.min(MAX_CURVE_OFFSET, data.curveOffset));
            this.splineTension = Math.max(0, Math.min(100, data.splineTension));
            this.naturalRoughness = Math.max(0, Math.min(100, data.naturalRoughness));
            this.followTerrain = data.followTerrain;
            this.caveMode = data.caveMode;
            this.buildAboveGround = data.buildAboveGround;
            this.filled = data.filled;
            this.layerMode = LayerMode.fromString(data.layerMode);
            this.activeLayerY = Math.max(-64, Math.min(320, data.activeLayerY + offY));
            this.seed = data.seed;

            this.points.clear();
            this.initialStates.clear();
            this.lockedHeights.clear();
            this.unloadedChunks.clear();

            for (BlockPos p : parsedPoints) {
                this.points.add(relocated ? p.offset(offX, offY, offZ).immutable() : p);
            }
            this.selectedPointIndex = getActivePointCount() - 1;

            // Only restore old terrain locks & Auto-Hide progress when loading at original coordinates
            if (!relocated) {
                if (data.lockedHeights != null) {
                    for (Map.Entry<String, Integer> e : data.lockedHeights.entrySet()) {
                        if (e.getKey() == null || e.getValue() == null) continue;
                        String[] parts = e.getKey().split(",");
                        if (parts.length == 2) {
                            try {
                                int x = Integer.parseInt(parts[0]);
                                int z = Integer.parseInt(parts[1]);
                                this.lockedHeights.put(ShapeCalculator.packXZ(x, z), e.getValue());
                            } catch (NumberFormatException ignored) {}
                        }
                    }
                }
                if (data.initialStates != null) {
                    for (Map.Entry<String, String> e : data.initialStates.entrySet()) {
                        if (e.getKey() == null || e.getValue() == null) continue;
                        String[] parts = e.getKey().split(",");
                        String val = e.getValue();
                        if (parts.length == 3 && val.length() >= 2 && val.charAt(1) == '|') {
                            try {
                                int x = Integer.parseInt(parts[0]);
                                int y = Integer.parseInt(parts[1]);
                                int z = Integer.parseInt(parts[2]);
                                boolean solid = val.charAt(0) == '1';
                                String blockKey = normalizeBlockKey(val.substring(2));
                                this.initialStates.put(new BlockPos(x, y, z), new BlockSnapshot(blockKey, solid, null));
                            } catch (NumberFormatException ignored) {}
                        }
                    }
                }
            }
            recalculate(level);
            return true;
        } catch (IOException | RuntimeException e) {
            return false;
        }
    }

    private static String normalizeBlockKey(String raw) {
        if (raw.startsWith("Block{")) {
            int close = raw.indexOf('}');
            if (close > 6) {
                String id = raw.substring(6, close);
                return "block." + id.replace(':', '.');
            }
        }
        return raw;
    }

    public boolean deletePreset(String rawName) {
        String name = sanitizePresetName(rawName);
        if (name.isEmpty()) return false;
        try {
            Path file = getPresetsDir().resolve(name + ".json");
            return Files.deleteIfExists(file);
        } catch (IOException | RuntimeException e) {
            return false;
        }
    }

    private static class GlobalSettings {
        boolean enabled = true;
        String mode = "NATURAL_PATH";
        String color = "CYAN";
        int width = 3;
        int height = 1;
        int curveOffset = 3;
        int splineTension = DEFAULT_SPLINE_TENSION;
        int naturalRoughness = 35;
        boolean followTerrain = true;
        boolean caveMode = false;
        boolean buildAboveGround = false;
        boolean filled = false;
        boolean hidePlacedBlocks = true;
        boolean livePreview = true;
        int opacity = 40;
        int renderDistance = 128;
        String hudPosition = "TOP_CENTER";
    }

    private static class ProjectData {
        String mode;
        int width = 3;
        int height = 1;
        int curveOffset = 3;
        int splineTension = DEFAULT_SPLINE_TENSION;
        int naturalRoughness = 35;
        boolean followTerrain = true;
        boolean caveMode = false;
        boolean buildAboveGround = false;
        boolean filled = false;
        String layerMode = "ALL";
        int activeLayerY = 64;
        long seed = 1337L;
        List<int[]> points;
        Map<String, Integer> lockedHeights;
        Map<String, String> initialStates;
    }
}
