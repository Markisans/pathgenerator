package name.modid;

import net.minecraft.core.BlockPos;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

public final class ShapeCalculator {
    public static final int MAX_BLOCKS = 65_536;

    public record ComputeResult(Set<BlockPos> blocks, boolean truncated) {}

    private ShapeCalculator() {}

    public static long packXZ(int x, int z) {
        return (((long) x) << 32) | (z & 0xFFFFFFFFL);
    }

    public static int unpackX(long key) {
        return (int) (key >> 32);
    }

    public static int unpackZ(long key) {
        return (int) key;
    }

    public static ComputeResult compute(PathState state, List<BlockPos> pts, Level level, boolean persistLock) {
        if (pts == null || pts.size() < 2) {
            return new ComputeResult(Set.of(), false);
        }
        Map<Long, Integer> columnCache = new HashMap<>();
        return switch (state.getMode()) {
            case NATURAL_PATH -> computeNaturalPath(pts, state, level, columnCache, persistLock);
            case CURVE -> computeCurve(pts, state, level, columnCache, persistLock);
            case ARCH -> computeArch(pts.get(0), pts.get(1), state);
            case CIRCLE -> computeCircle(pts.get(0), pts.get(1), state, level, columnCache, persistLock);
            case SQUARE -> computeSquare(pts.get(0), pts.get(1), state, level, columnCache, persistLock);
        };
    }

    private static int resolveTargetY(Level level, int x, int baseY, int z, PathState state,
                                      Map<Long, Integer> columnCache, boolean persistLock) {
        int surfaceY = (state.isFollowTerrain() && level != null)
                ? snapToSurfaceY(level, x, baseY, z, state.getLockedHeights(), columnCache, persistLock)
                : baseY;
        return state.isBuildAboveGround() ? (surfaceY + 1) : surfaceY;
    }

    private static boolean addExtrudedColumn(Set<BlockPos> result, int x, int baseY, int z, int height) {
        for (int dy = 0; dy < height; dy++) {
            if (result.size() >= MAX_BLOCKS) {
                return true;
            }
            result.add(new BlockPos(x, baseY + dy, z));
        }
        return false;
    }

    private static ComputeResult computeNaturalPath(List<BlockPos> pts, PathState state, Level level,
                                                    Map<Long, Integer> columnCache, boolean persistLock) {
        Set<BlockPos> result = new LinkedHashSet<>();
        boolean truncated = false;
        List<Vec3> centerline = sampleSplinePoints(pts, state.getCurveOffset(), true, state.getSeed());
        double baseRadius = (state.getWidth() - 1) / 2.0;
        double roughness = state.getNaturalRoughness() / 100.0;
        int height = state.getHeight();

        outer:
        for (int i = 0; i < centerline.size(); i++) {
            Vec3 c = centerline.get(i);
            double localRadius = baseRadius;
            if (roughness > 0.01 && baseRadius > 0.0) {
                double n = valueNoise(i * 0.18, state.getSeed());
                localRadius = Math.max(0.2, baseRadius + (n - 0.5) * 1.6 * roughness);
            }

            int rCeil = (int) Math.ceil(localRadius + 0.5);
            int cx = (int) Math.floor(c.x);
            int cy = (int) Math.floor(c.y);
            int cz = (int) Math.floor(c.z);

            for (int dx = -rCeil; dx <= rCeil; dx++) {
                for (int dz = -rCeil; dz <= rCeil; dz++) {
                    double dist = Math.sqrt(dx * dx + dz * dz);
                    double edgeJitter = roughness > 0.01
                            ? (hash2D(cx + dx, cz + dz, state.getSeed()) - 0.5) * 0.9 * roughness
                            : 0.0;
                    if (dist <= localRadius + 0.35 + edgeJitter) {
                        int bx = cx + dx;
                        int bz = cz + dz;
                        int by = resolveTargetY(level, bx, cy, bz, state, columnCache, persistLock);
                        if (addExtrudedColumn(result, bx, by, bz, height)) {
                            truncated = true;
                            break outer;
                        }
                    }
                }
            }
        }
        return new ComputeResult(result, truncated);
    }

    private static ComputeResult computeCurve(List<BlockPos> pts, PathState state, Level level,
                                              Map<Long, Integer> columnCache, boolean persistLock) {
        Set<BlockPos> result = new LinkedHashSet<>();
        boolean truncated = false;
        List<Vec3> centerline = sampleSplinePoints(pts, state.getCurveOffset(), false, state.getSeed());
        double radius = (state.getWidth() - 1) / 2.0;
        int rCeil = (int) Math.ceil(radius);
        int height = state.getHeight();

        outer:
        for (Vec3 c : centerline) {
            int cx = (int) Math.floor(c.x);
            int cy = (int) Math.floor(c.y);
            int cz = (int) Math.floor(c.z);

            if (state.getWidth() <= 1) {
                int by = resolveTargetY(level, cx, cy, cz, state, columnCache, persistLock);
                if (addExtrudedColumn(result, cx, by, cz, height)) {
                    truncated = true;
                    break outer;
                }
            } else {
                for (int dx = -rCeil; dx <= rCeil; dx++) {
                    for (int dz = -rCeil; dz <= rCeil; dz++) {
                        if (Math.sqrt(dx * dx + dz * dz) <= radius + 0.35) {
                            int bx = cx + dx;
                            int bz = cz + dz;
                            int by = resolveTargetY(level, bx, cy, bz, state, columnCache, persistLock);
                            if (addExtrudedColumn(result, bx, by, bz, height)) {
                                truncated = true;
                                break outer;
                            }
                        }
                    }
                }
            }
        }
        return new ComputeResult(result, truncated);
    }

    /**
     * Dedicated 2-point vertical Arch / Bridge mode (curves upward for positive curveOffset,
     * downward like a suspension bridge for negative curveOffset).
     */
    private static ComputeResult computeArch(BlockPos p1, BlockPos p2, PathState state) {
        Set<BlockPos> result = new LinkedHashSet<>();
        boolean truncated = false;

        Vec3 a = Vec3.atCenterOf(p1);
        Vec3 b = Vec3.atCenterOf(p2);
        double dx = b.x - a.x;
        double dz = b.z - a.z;
        double horiz = Math.sqrt(dx * dx + dz * dz);
        double dist = a.distanceTo(b);
        int archPeak = state.getCurveOffset();
        int width = state.getWidth();
        int height = state.getHeight();
        int yShift = state.isBuildAboveGround() ? 1 : 0;

        double perpX = horiz > 0.001 ? -dz / horiz : 1.0;
        double perpZ = horiz > 0.001 ? dx / horiz : 0.0;

        int steps = Math.max(24, (int) Math.ceil((dist + Math.abs(archPeak) * 2.5) * 4.0));
        double halfW = (width - 1) / 2.0;
        int wSteps = Math.max(1, (int) Math.ceil(width * 2.0));

        outer:
        for (int i = 0; i <= steps; i++) {
            double t = (double) i / steps;
            double cx = a.x + (b.x - a.x) * t;
            double cz = a.z + (b.z - a.z) * t;
            double archY = 4.0 * archPeak * t * (1.0 - t);
            double cy = a.y + (b.y - a.y) * t + archY;
            int by = (int) Math.floor(cy) + yShift;

            if (width <= 1) {
                int bx = (int) Math.floor(cx);
                int bz = (int) Math.floor(cz);
                if (addExtrudedColumn(result, bx, by, bz, height)) {
                    truncated = true;
                    break outer;
                }
            } else {
                for (int w = 0; w <= wSteps; w++) {
                    double frac = (double) w / wSteps;
                    double lateral = -halfW + frac * (width - 1);
                    int bx = (int) Math.floor(cx + perpX * lateral);
                    int bz = (int) Math.floor(cz + perpZ * lateral);
                    if (addExtrudedColumn(result, bx, by, bz, height)) {
                        truncated = true;
                        break outer;
                    }
                }
            }
        }
        return new ComputeResult(result, truncated);
    }

    private static ComputeResult computeCircle(BlockPos center, BlockPos edge, PathState state, Level level,
                                               Map<Long, Integer> columnCache, boolean persistLock) {
        Set<BlockPos> result = new LinkedHashSet<>();
        boolean truncated = false;
        double dx = edge.getX() - center.getX();
        double dz = edge.getZ() - center.getZ();
        double radius = Math.sqrt(dx * dx + dz * dz);
        int height = state.getHeight();

        if (radius < 0.5) {
            int by = resolveTargetY(level, center.getX(), center.getY(), center.getZ(), state, columnCache, persistLock);
            truncated = addExtrudedColumn(result, center.getX(), by, center.getZ(), height);
            return new ComputeResult(result, truncated);
        }

        int rCeil = (int) Math.ceil(radius + 1);
        double thickness = Math.max(1.0, state.getWidth());
        double innerRadius = Math.max(0.0, radius - thickness + 0.5);
        int baseY = center.getY();

        outer:
        for (int x = -rCeil; x <= rCeil; x++) {
            for (int z = -rCeil; z <= rCeil; z++) {
                double d = Math.sqrt(x * x + z * z);
                boolean include = state.isFilled()
                        ? (d <= radius + 0.4)
                        : (d <= radius + 0.45 && d >= innerRadius - 0.45);
                if (include) {
                    int bx = center.getX() + x;
                    int bz = center.getZ() + z;
                    int by = resolveTargetY(level, bx, baseY, bz, state, columnCache, persistLock);
                    if (addExtrudedColumn(result, bx, by, bz, height)) {
                        truncated = true;
                        break outer;
                    }
                }
            }
        }
        return new ComputeResult(result, truncated);
    }

    private static ComputeResult computeSquare(BlockPos p1, BlockPos p2, PathState state, Level level,
                                               Map<Long, Integer> columnCache, boolean persistLock) {
        Set<BlockPos> result = new LinkedHashSet<>();
        boolean truncated = false;
        int minX = Math.min(p1.getX(), p2.getX());
        int maxX = Math.max(p1.getX(), p2.getX());
        int minZ = Math.min(p1.getZ(), p2.getZ());
        int maxZ = Math.max(p1.getZ(), p2.getZ());
        int baseY = p1.getY();
        int border = Math.max(1, state.getWidth());
        int height = state.getHeight();

        outer:
        for (int x = minX; x <= maxX; x++) {
            for (int z = minZ; z <= maxZ; z++) {
                boolean include = state.isFilled()
                        || (x - minX < border) || (maxX - x < border)
                        || (z - minZ < border) || (maxZ - z < border);
                if (include) {
                    int by = resolveTargetY(level, x, baseY, z, state, columnCache, persistLock);
                    if (addExtrudedColumn(result, x, by, z, height)) {
                        truncated = true;
                        break outer;
                    }
                }
            }
        }
        return new ComputeResult(result, truncated);
    }

    private static List<Vec3> sampleSplinePoints(List<BlockPos> pts, int curveOffset, boolean organicSway, long seed) {
        List<Vec3> samples = new ArrayList<>();
        if (pts.size() == 2) {
            Vec3 a = Vec3.atCenterOf(pts.get(0));
            Vec3 b = Vec3.atCenterOf(pts.get(1));
            double dist = a.distanceTo(b);
            int steps = Math.max(16, (int) Math.ceil(dist * 3.0));
            double dx = b.x - a.x;
            double dz = b.z - a.z;
            double horiz = Math.sqrt(dx * dx + dz * dz);
            double perpX = horiz > 0.001 ? -dz / horiz : 0.0;
            double perpZ = horiz > 0.001 ? dx / horiz : 0.0;

            for (int i = 0; i <= steps; i++) {
                double t = (double) i / steps;
                double x = a.x + (b.x - a.x) * t;
                double y = a.y + (b.y - a.y) * t;
                double z = a.z + (b.z - a.z) * t;

                double bend = 4.0 * curveOffset * t * (1.0 - t);
                if (organicSway) {
                    double sway = Math.sin(t * Math.PI * 2.0) * (Math.min(3.5, dist * 0.07)) * (valueNoise(t * 2.5, seed) - 0.5) * 2.0;
                    x += perpX * (bend + sway);
                    z += perpZ * (bend + sway);
                } else {
                    x += perpX * bend;
                    z += perpZ * bend;
                }
                samples.add(new Vec3(x, y, z));
            }
            return samples;
        }

        List<Vec3> ctrl = new ArrayList<>();
        ctrl.add(Vec3.atCenterOf(pts.get(0)));
        for (BlockPos p : pts) ctrl.add(Vec3.atCenterOf(p));
        ctrl.add(Vec3.atCenterOf(pts.get(pts.size() - 1)));

        for (int i = 1; i < ctrl.size() - 2; i++) {
            Vec3 p0 = ctrl.get(i - 1);
            Vec3 p1 = ctrl.get(i);
            Vec3 p2 = ctrl.get(i + 1);
            Vec3 p3 = ctrl.get(i + 2);

            double segDist = p1.distanceTo(p2);
            int steps = Math.max(10, (int) Math.ceil(segDist * 3.0));
            for (int s = 0; s <= steps; s++) {
                double t = (double) s / steps;
                samples.add(catmullRom(p0, p1, p2, p3, t));
            }
        }
        return samples;
    }

    private static Vec3 catmullRom(Vec3 p0, Vec3 p1, Vec3 p2, Vec3 p3, double t) {
        double t2 = t * t;
        double t3 = t2 * t;
        double x = 0.5 * ((2.0 * p1.x) + (-p0.x + p2.x) * t + (2.0 * p0.x - 5.0 * p1.x + 4.0 * p2.x - p3.x) * t2 + (-p0.x + 3.0 * p1.x - 3.0 * p2.x + p3.x) * t3);
        double y = 0.5 * ((2.0 * p1.y) + (-p0.y + p2.y) * t + (2.0 * p0.y - 5.0 * p1.y + 4.0 * p2.y - p3.y) * t2 + (-p0.y + 3.0 * p1.y - 3.0 * p2.y + p3.y) * t3);
        double z = 0.5 * ((2.0 * p1.z) + (-p0.z + p2.z) * t + (2.0 * p0.z - 5.0 * p1.z + 4.0 * p2.z - p3.z) * t2 + (-p0.z + 3.0 * p1.z - 3.0 * p2.z + p3.z) * t3);
        return new Vec3(x, y, z);
    }

    public static boolean isGroundBlock(BlockState state) {
        if (state.isAir() || !state.blocksMotion()) return false;
        if (state.is(BlockTags.LEAVES) || state.is(BlockTags.LOGS) || state.is(BlockTags.REPLACEABLE)) return false;
        return true;
    }

    /**
     * Unlimited terrain surface detection with O(1) Chunk Heightmap fallback,
     * per-column caching, and persistent height locking so dug blocks never pull holograms down.
     */
    public static int snapToSurfaceY(Level level, int x, int baseY, int z,
                                     Map<Long, Integer> lockedHeights,
                                     Map<Long, Integer> columnCache,
                                     boolean persistLock) {
        long key = packXZ(x, z);
        Integer locked = lockedHeights.get(key);
        if (locked != null) {
            return locked;
        }
        Integer cached = columnCache.get(key);
        if (cached != null) {
            return cached;
        }

        BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos(x, baseY, z);
        if (!level.isLoaded(cursor)) {
            return baseY;
        }

        int foundY = Integer.MIN_VALUE;

        // 1. Tight local window (+/- 6 blocks) for caves, tunnels, and under-bridge paths
        int bestDist = Integer.MAX_VALUE;
        for (int dy = -6; dy <= 6; dy++) {
            int y = baseY + dy;
            cursor.set(x, y, z);
            if (isGroundBlock(level.getBlockState(cursor)) && !isGroundBlock(level.getBlockState(cursor.above()))) {
                int dist = Math.abs(dy);
                if (dist < bestDist) {
                    bestDist = dist;
                    foundY = y;
                }
            }
        }

        // 2. Unlimited height O(1) Chunk Heightmap fallback (covers full world height -64..320 without lag)
        if (foundY == Integer.MIN_VALUE) {
            int topY = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z) - 1;
            for (int step = 0; step < 64; step++) {
                int y = topY - step;
                cursor.set(x, y, z);
                if (isGroundBlock(level.getBlockState(cursor)) && !isGroundBlock(level.getBlockState(cursor.above()))) {
                    foundY = y;
                    break;
                }
            }
        }

        if (foundY == Integer.MIN_VALUE) {
            foundY = baseY;
        }

        columnCache.put(key, foundY);
        if (persistLock) {
            lockedHeights.put(key, foundY);
        }
        return foundY;
    }

    private static double hash2D(int x, int z, long seed) {
        long h = (x * 374761393L) ^ (z * 668265263L) ^ (seed * 1442695040888963407L);
        h = (h ^ (h >>> 13)) * 1274126177L;
        h = h ^ (h >>> 16);
        return ((h & 0xFFFFL) / 65535.0);
    }

    private static double valueNoise(double t, long seed) {
        int i = (int) Math.floor(t);
        double f = t - i;
        double u = f * f * (3.0 - 2.0 * f);
        double a = hash2D(i, 0, seed);
        double b = hash2D(i + 1, 0, seed);
        return a + (b - a) * u;
    }
}
