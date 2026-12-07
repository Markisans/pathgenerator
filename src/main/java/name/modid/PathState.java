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
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

public class PathState {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    private boolean enabled = true;
    private ShapeMode mode = ShapeMode.NATURAL_PATH;
    private HologramColor color = HologramColor.CYAN;
    private int width = 3;
    private int curveOffset = 3;
    private int naturalRoughness = 35;
    private boolean followTerrain = true;
    // false (DEFAULT) = hugs the EXACT ground/marked block (surfaceY) like Litematica block overlay
    // true = places ghost blocks 1 block ABOVE the ground (surfaceY + 1) for walls/structures
    private boolean buildAboveGround = false;
    private boolean filled = false;
    private boolean hidePlacedBlocks = true;
    private long seed = 1337L;
    private long lastToggleTimeMs = 0L;

    private final List<BlockPos> points = new ArrayList<>();
    private final Set<BlockPos> cachedBlocks = new LinkedHashSet<>();
    private final Map<BlockPos, BlockState> initialStates = new HashMap<>();

    public boolean isEnabled() { return enabled; }
    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
        this.lastToggleTimeMs = System.currentTimeMillis();
    }
    public void toggleEnabled() { setEnabled(!this.enabled); }
    public long getLastToggleTimeMs() { return lastToggleTimeMs; }

    public ShapeMode getMode() { return mode; }
    public void setMode(ShapeMode mode, Level level) {
        this.mode = mode;
        recalculate(level);
    }

    public HologramColor getColor() { return color; }
    public void nextColor() { this.color = this.color.next(); }

    public int getWidth() { return width; }
    public void setWidth(int width, Level level) {
        this.width = Math.max(1, Math.min(9, width));
        recalculate(level);
    }

    public int getCurveOffset() { return curveOffset; }
    public void setCurveOffset(int curveOffset, Level level) {
        this.curveOffset = Math.max(-25, Math.min(25, curveOffset));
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
    public void toggleHidePlacedBlocks() { this.hidePlacedBlocks = !this.hidePlacedBlocks; }

    /**
     * Smart Auto-Hide:
     * - When building above ground (+1 Y): hides as soon as a solid block is placed there.
     * - When hugging ground blocks (Nempel Blok): hides as soon as the player replaces/shovels
     *   the block into something different from its initial state (so initial grass stays visible!).
     */
    public boolean shouldHideBlock(Level level, BlockPos pos) {
        if (!hidePlacedBlocks || level == null) {
            return false;
        }
        BlockState current = level.getBlockState(pos);
        if (buildAboveGround) {
            return current.blocksMotion();
        }
        BlockState initial = initialStates.get(pos);
        if (initial == null) {
            return false;
        }
        return !current.equals(initial);
    }

    public long getSeed() { return seed; }
    public void rerollSeed(Level level) {
        this.seed = System.nanoTime() ^ (this.seed * 31L);
        recalculate(level);
    }

    public List<BlockPos> getPoints() { return Collections.unmodifiableList(points); }
    public Set<BlockPos> getCachedBlocks() { return Collections.unmodifiableSet(cachedBlocks); }

    public void setFirstPoint(BlockPos pos, Level level) {
        points.clear();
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
    }

    public void recalculate(Level level) {
        cachedBlocks.clear();
        initialStates.clear();
        if (points.size() < 2) return;
        Set<BlockPos> computed = ShapeCalculator.compute(this, level);
        cachedBlocks.addAll(computed);
        if (level != null) {
            for (BlockPos pos : computed) {
                initialStates.put(pos, level.getBlockState(pos));
            }
        }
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

    private Path getPresetFile() {
        return FabricLoader.getInstance().getConfigDir()
                .resolve("pathgenerator")
                .resolve("preset.json");
    }

    public boolean savePreset() {
        try {
            Path file = getPresetFile();
            Files.createDirectories(file.getParent());
            PresetData data = new PresetData();
            data.mode = mode.name();
            data.color = color.name();
            data.width = width;
            data.curveOffset = curveOffset;
            data.naturalRoughness = naturalRoughness;
            data.followTerrain = followTerrain;
            data.buildAboveGround = buildAboveGround;
            data.filled = filled;
            data.hidePlacedBlocks = hidePlacedBlocks;
            data.seed = seed;
            data.points = new ArrayList<>();
            for (BlockPos p : points) {
                data.points.add(new int[]{p.getX(), p.getY(), p.getZ()});
            }
            Files.writeString(file, GSON.toJson(data));
            return true;
        } catch (IOException e) {
            return false;
        }
    }

    public boolean loadPreset(Level level) {
        try {
            Path file = getPresetFile();
            if (!Files.exists(file)) return false;
            PresetData data = GSON.fromJson(Files.readString(file), PresetData.class);
            if (data == null) return false;
            this.mode = ShapeMode.fromString(data.mode);
            try { this.color = HologramColor.valueOf(data.color); } catch (Exception ignored) {}
            this.width = Math.max(1, Math.min(9, data.width));
            this.curveOffset = Math.max(-25, Math.min(25, data.curveOffset));
            this.naturalRoughness = Math.max(0, Math.min(100, data.naturalRoughness));
            this.followTerrain = data.followTerrain;
            this.buildAboveGround = data.buildAboveGround;
            this.filled = data.filled;
            this.hidePlacedBlocks = data.hidePlacedBlocks;
            this.seed = data.seed;
            this.points.clear();
            if (data.points != null) {
                for (int[] coords : data.points) {
                    if (coords.length == 3) {
                        this.points.add(new BlockPos(coords[0], coords[1], coords[2]));
                    }
                }
            }
            recalculate(level);
            return true;
        } catch (IOException e) {
            return false;
        }
    }

    private static class PresetData {
        String mode;
        String color;
        int width;
        int curveOffset;
        int naturalRoughness;
        boolean followTerrain;
        boolean buildAboveGround = false;
        boolean filled;
        boolean hidePlacedBlocks = true;
        long seed;
        List<int[]> points;
    }
}
