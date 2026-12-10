package name.modid;

import net.minecraft.core.BlockPos;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

public final class ShapeCalculator {
    public static final int MAX_BLOCKS = 65_536;
    public static final int MAX_ITERATIONS = 400_000;
    public static final int PREVIEW_MAX_BLOCKS = 8_192;
    public static final int PREVIEW_MAX_ITERATIONS = 60_000;
    public static final int MAX_CIRCLE_RADIUS = 256;
    public static final int MAX_SQUARE_SPAN = 512;
    public static final int MAX_STEPS_PER_SEGMENT = 1536;
    public static final int MAX_FALLBACK_DOWNSCAN = 128;

    public record ComputeResult(Set<BlockPos> blocks, boolean truncated, boolean sampled, Set<Long> unloadedChunks) {}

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
        return compute(state, pts, level, persistLock, MAX_BLOCKS, MAX_ITERATIONS, false);
    }

    public static ComputeResult computePreview(PathState state, List<BlockPos> pts, Level level) {
        return compute(state, pts, level, false, PREVIEW_MAX_BLOCKS, PREVIEW_MAX_ITERATIONS, true);
    }

    public static ComputeResult compute(PathState state, List<BlockPos> pts, Level level,
                                        boolean persistLock, int maxBlocks, int maxIterations, boolean previewMode) {
        if (pts == null || pts.size() < 2) {
            return new ComputeResult(Set.of(), false, false, Set.of());
        }
        Map<Long, Integer> columnCache = new HashMap<>();
        Set<Long> unloaded = new HashSet<>();
        return switch (state.getMode()) {
            case NATURAL_PATH -> computeNaturalPath(pts, state, level, columnCache, unloaded, persistLock, maxBlocks, maxIterations, previewMode);
            case CURVE -> computeCurve(pts, state, level, columnCache, unloaded, persistLock, maxBlocks, maxIterations, previewMode);
            case ARCH -> computeArch(pts.get(0), pts.get(1), state, level, maxBlocks, maxIterations, previewMode);
            case CIRCLE -> computeCircle(pts.get(0), pts.get(1), state, level, columnCache, unloaded, persistLock, maxBlocks, maxIterations, previewMode);
            case SQUARE -> computeSquare(pts.get(0), pts.get(1), state, level, columnCache, unloaded, persistLock, maxBlocks, maxIterations, previewMode);
        };
    }

    private static int resolveTargetY(Level level, int x, int baseY, int z, PathState state,
                                      Map<Long, Integer> columnCache, Set<Long> unloaded, boolean persistLock) {
        int surfaceY = (state.isFollowTerrain() && level != null)
                ? snapToSurfaceY(level, x, baseY, z, state.isCaveMode(), state.getLockedHeights(), columnCache, unloaded, persistLock)
                : baseY;
        return state.isBuildAboveGround() ? (surfaceY + 1) : surfaceY;
    }

    private static int effectivePreviewLayers(int height, boolean previewMode) {
        return (previewMode && height > 3) ? 3 : height;
    }

    private static boolean addExtrudedColumn(Set<BlockPos> result, Level level, int x, int baseY, int z,
                                             int height, int maxBlocks, boolean previewMode) {
        if (previewMode && height > 3) {
            // In preview for tall shapes, emit base, middle, and top layers so full footprint & exact height stay visible
            int[] layers = {0, height / 2, height - 1};
            for (int dy : layers) {
                int y = baseY + dy;
                if (level != null && level.isOutsideBuildHeight(y)) continue;
                if (result.size() >= maxBlocks) return true;
                result.add(new BlockPos(x, y, z));
            }
            return false;
        }
        for (int dy = 0; dy < height; dy++) {
            int y = baseY + dy;
            if (level != null && level.isOutsideBuildHeight(y)) {
                continue;
            }
            if (result.size() >= maxBlocks) {
                return true;
            }
            result.add(new BlockPos(x, y, z));
        }
        return false;
    }

    private static ComputeResult computeNaturalPath(List<BlockPos> pts, PathState state, Level level,
                                                    Map<Long, Integer> columnCache, Set<Long> unloaded,
                                                    boolean persistLock, int maxBlocks, int maxIterations, boolean previewMode) {
        Set<BlockPos> result = new LinkedHashSet<>();
        boolean truncated = false;
        int height = state.getHeight();
        boolean sampled = previewMode && height > 3;

        List<Vec3> centerline = sampleSplinePoints(pts, state.getCurveOffset(), state.getSplineTension(), true, state.getSeed());
        double baseRadius = (state.getWidth() - 1) / 2.0;
        double roughness = state.getNaturalRoughness() / 100.0;
        int stepStride = 1;
        if (previewMode) {
            int estBlocks = (int) Math.min(Integer.MAX_VALUE,
                    (long) centerline.size() * Math.max(1, state.getWidth()) * effectivePreviewLayers(height, true));
            if (estBlocks > maxBlocks) {
                stepStride = estBlocks > maxBlocks * 2 ? 3 : 2;
                sampled = true;
            }
        }

        int iterations = 0;
        int lastIdx = centerline.size() - 1;

        outer:
        for (int i = 0; i <= lastIdx; i += stepStride) {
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
                    if (++iterations > maxIterations) {
                        truncated = true;
                        break outer;
                    }
                    double dist = Math.sqrt(dx * dx + dz * dz);
                    double edgeJitter = roughness > 0.01
                            ? (hash2D(cx + dx, cz + dz, state.getSeed()) - 0.5) * 0.9 * roughness
                            : 0.0;
                    if (dist <= localRadius + 0.35 + edgeJitter) {
                        int bx = cx + dx;
                        int bz = cz + dz;
                        int by = resolveTargetY(level, bx, cy, bz, state, columnCache, unloaded, persistLock);
                        if (addExtrudedColumn(result, level, bx, by, bz, height, maxBlocks, previewMode)) {
                            truncated = true;
                            break outer;
                        }
                    }
                }
            }
            if (stepStride > 1 && i < lastIdx && i + stepStride > lastIdx) {
                i = lastIdx - stepStride;
            }
        }
        return new ComputeResult(result, truncated, sampled, unloaded);
    }

    private static ComputeResult computeCurve(List<BlockPos> pts, PathState state, Level level,
                                              Map<Long, Integer> columnCache, Set<Long> unloaded,
                                              boolean persistLock, int maxBlocks, int maxIterations, boolean previewMode) {
        Set<BlockPos> result = new LinkedHashSet<>();
        boolean truncated = false;
        int height = state.getHeight();
        boolean sampled = previewMode && height > 3;

        List<Vec3> centerline = sampleSplinePoints(pts, state.getCurveOffset(), state.getSplineTension(), false, state.getSeed());
        double radius = (state.getWidth() - 1) / 2.0;
        int rCeil = (int) Math.ceil(radius);
        int stepStride = 1;
        if (previewMode) {
            int estBlocks = (int) Math.min(Integer.MAX_VALUE,
                    (long) centerline.size() * Math.max(1, state.getWidth()) * effectivePreviewLayers(height, true));
            if (estBlocks > maxBlocks) {
                stepStride = estBlocks > maxBlocks * 2 ? 3 : 2;
                sampled = true;
            }
        }

        int iterations = 0;
        int lastIdx = centerline.size() - 1;

        outer:
        for (int i = 0; i <= lastIdx; i += stepStride) {
            Vec3 c = centerline.get(i);
            int cx = (int) Math.floor(c.x);
            int cy = (int) Math.floor(c.y);
            int cz = (int) Math.floor(c.z);

            if (state.getWidth() <= 1) {
                if (++iterations > maxIterations) {
                    truncated = true;
                    break outer;
                }
                int by = resolveTargetY(level, cx, cy, cz, state, columnCache, unloaded, persistLock);
                if (addExtrudedColumn(result, level, cx, by, cz, height, maxBlocks, previewMode)) {
                    truncated = true;
                    break outer;
                }
            } else {
                for (int dx = -rCeil; dx <= rCeil; dx++) {
                    for (int dz = -rCeil; dz <= rCeil; dz++) {
                        if (++iterations > maxIterations) {
                            truncated = true;
                            break outer;
                        }
                        if (Math.sqrt(dx * dx + dz * dz) <= radius + 0.35) {
                            int bx = cx + dx;
                            int bz = cz + dz;
                            int by = resolveTargetY(level, bx, cy, bz, state, columnCache, unloaded, persistLock);
                            if (addExtrudedColumn(result, level, bx, by, bz, height, maxBlocks, previewMode)) {
                                truncated = true;
                                break outer;
                            }
                        }
                    }
                }
            }
            if (stepStride > 1 && i < lastIdx && i + stepStride > lastIdx) {
                i = lastIdx - stepStride;
            }
        }
        return new ComputeResult(result, truncated, sampled, unloaded);
    }

    private static ComputeResult computeArch(BlockPos p1, BlockPos p2, PathState state, Level level,
                                             int maxBlocks, int maxIterations, boolean previewMode) {
        Set<BlockPos> result = new LinkedHashSet<>();
        boolean truncated = false;
        int height = state.getHeight();
        boolean sampled = previewMode && height > 3;

        Vec3 a = Vec3.atCenterOf(p1);
        Vec3 b = Vec3.atCenterOf(p2);
        double dx = b.x - a.x;
        double dz = b.z - a.z;
        double horiz = Math.sqrt(dx * dx + dz * dz);
        double dist = a.distanceTo(b);
        int archPeak = state.getCurveOffset();
        int width = state.getWidth();
        int yShift = state.isBuildAboveGround() ? 1 : 0;

        double perpX = horiz > 0.001 ? -dz / horiz : 1.0;
        double perpZ = horiz > 0.001 ? dx / horiz : 0.0;

        int rawSteps = Math.max(24, (int) Math.ceil((dist + Math.abs(archPeak) * 2.5) * 4.0));
        int steps = Math.min(MAX_STEPS_PER_SEGMENT, rawSteps);
        if (rawSteps > MAX_STEPS_PER_SEGMENT) truncated = true;

        int stepStride = 1;
        if (previewMode) {
            long estBlocks = (long) Math.ceil(dist + Math.abs(archPeak) * 2.0) * width * effectivePreviewLayers(height, true);
            if (estBlocks > maxBlocks) {
                stepStride = estBlocks > maxBlocks * 2L ? 3 : 2;
                sampled = true;
            }
        }

        double halfW = (width - 1) / 2.0;
        int wSteps = Math.max(1, (int) Math.ceil(width * 2.0));
        int iterations = 0;

        outer:
        for (int i = 0; i <= steps; i += stepStride) {
            double t = (double) i / steps;
            double cx = a.x + (b.x - a.x) * t;
            double cz = a.z + (b.z - a.z) * t;
            double archY = 4.0 * archPeak * t * (1.0 - t);
            double cy = a.y + (b.y - a.y) * t + archY;
            int by = (int) Math.floor(cy) + yShift;

            if (width <= 1) {
                if (++iterations > maxIterations) {
                    truncated = true;
                    break outer;
                }
                int bx = (int) Math.floor(cx);
                int bz = (int) Math.floor(cz);
                if (addExtrudedColumn(result, level, bx, by, bz, height, maxBlocks, previewMode)) {
                    truncated = true;
                    break outer;
                }
            } else {
                for (int w = 0; w <= wSteps; w++) {
                    if (++iterations > maxIterations) {
                        truncated = true;
                        break outer;
                    }
                    double frac = (double) w / wSteps;
                    double lateral = -halfW + frac * (width - 1);
                    int bx = (int) Math.floor(cx + perpX * lateral);
                    int bz = (int) Math.floor(cz + perpZ * lateral);
                    if (addExtrudedColumn(result, level, bx, by, bz, height, maxBlocks, previewMode)) {
                        truncated = true;
                        break outer;
                    }
                }
            }
            if (stepStride > 1 && i < steps && i + stepStride > steps) {
                i = steps - stepStride;
            }
        }
        return new ComputeResult(result, truncated, sampled, Set.of());
    }

    private static ComputeResult computeCircle(BlockPos center, BlockPos edge, PathState state, Level level,
                                               Map<Long, Integer> columnCache, Set<Long> unloaded,
                                               boolean persistLock, int maxBlocks, int maxIterations, boolean previewMode) {
        Set<BlockPos> result = new LinkedHashSet<>();
        boolean truncated = false;
        int height = state.getHeight();
        boolean sampled = previewMode && height > 3;

        double dx = edge.getX() - center.getX();
        double dz = edge.getZ() - center.getZ();
        double radius = Math.sqrt(dx * dx + dz * dz);

        if (radius > MAX_CIRCLE_RADIUS) {
            radius = MAX_CIRCLE_RADIUS;
            truncated = true;
        }

        if (radius < 0.5) {
            int by = resolveTargetY(level, center.getX(), center.getY(), center.getZ(), state, columnCache, unloaded, persistLock);
            truncated |= addExtrudedColumn(result, level, center.getX(), by, center.getZ(), height, maxBlocks, previewMode);
            return new ComputeResult(result, truncated, sampled, unloaded);
        }

        double outerLim = state.isFilled() ? (radius + 0.4) : (radius + 0.45);
        double outerLimSq = outerLim * outerLim;
        int rCeil = (int) Math.ceil(outerLim);
        double thickness = Math.max(1.0, state.getWidth());
        double innerLim = Math.max(0.0, radius - thickness + 0.05);
        double innerLimSq = innerLim * innerLim;

        int colStride = 1;
        if (previewMode) {
            double estCols = (state.isFilled() || innerLim <= 0.0)
                    ? (Math.PI * outerLim * outerLim)
                    : (Math.PI * (outerLim * outerLim - innerLim * innerLim));
            double estBlocks = estCols * effectivePreviewLayers(height, true);
            if (estBlocks > maxBlocks) {
                colStride = Math.max(2, Math.min(6, (int) Math.ceil(Math.sqrt(estBlocks / maxBlocks))));
                sampled = true;
            }
        }

        int baseY = center.getY();
        int iterations = 0;

        outer:
        for (int x = -rCeil; x <= rCeil; x += colStride) {
            double remOuter = outerLimSq - (double) x * x;
            if (remOuter < 0.0) continue;
            int zMax = (int) Math.floor(Math.sqrt(remOuter));

            if (state.isFilled() || innerLim <= 0.0) {
                for (int z = -zMax; z <= zMax; z += colStride) {
                    if (++iterations > maxIterations) { truncated = true; break outer; }
                    int bx = center.getX() + x;
                    int bz = center.getZ() + z;
                    int by = resolveTargetY(level, bx, baseY, bz, state, columnCache, unloaded, persistLock);
                    if (addExtrudedColumn(result, level, bx, by, bz, height, maxBlocks, previewMode)) { truncated = true; break outer; }
                }
            } else {
                double remInner = innerLimSq - (double) x * x;
                int zSkip = remInner > 0.0 ? (int) Math.ceil(Math.sqrt(remInner)) : 0;

                if (zSkip <= 0) {
                    for (int z = -zMax; z <= zMax; z += colStride) {
                        if (++iterations > maxIterations) { truncated = true; break outer; }
                        int bx = center.getX() + x;
                        int bz = center.getZ() + z;
                        int by = resolveTargetY(level, bx, baseY, bz, state, columnCache, unloaded, persistLock);
                        if (addExtrudedColumn(result, level, bx, by, bz, height, maxBlocks, previewMode)) { truncated = true; break outer; }
                    }
                } else {
                    for (int z = -zMax; z <= -zSkip; z += colStride) {
                        if (++iterations > maxIterations) { truncated = true; break outer; }
                        int bx = center.getX() + x;
                        int bz = center.getZ() + z;
                        int by = resolveTargetY(level, bx, baseY, bz, state, columnCache, unloaded, persistLock);
                        if (addExtrudedColumn(result, level, bx, by, bz, height, maxBlocks, previewMode)) { truncated = true; break outer; }
                    }
                    for (int z = zSkip; z <= zMax; z += colStride) {
                        if (++iterations > maxIterations) { truncated = true; break outer; }
                        int bx = center.getX() + x;
                        int bz = center.getZ() + z;
                        int by = resolveTargetY(level, bx, baseY, bz, state, columnCache, unloaded, persistLock);
                        if (addExtrudedColumn(result, level, bx, by, bz, height, maxBlocks, previewMode)) { truncated = true; break outer; }
                    }
                }
            }
        }
        return new ComputeResult(result, truncated, sampled, unloaded);
    }

    private static ComputeResult computeSquare(BlockPos p1, BlockPos p2, PathState state, Level level,
                                               Map<Long, Integer> columnCache, Set<Long> unloaded,
                                               boolean persistLock, int maxBlocks, int maxIterations, boolean previewMode) {
        Set<BlockPos> result = new LinkedHashSet<>();
        boolean truncated = false;
        int height = state.getHeight();
        boolean sampled = previewMode && height > 3;

        int minX = Math.min(p1.getX(), p2.getX());
        int maxX = Math.max(p1.getX(), p2.getX());
        int minZ = Math.min(p1.getZ(), p2.getZ());
        int maxZ = Math.max(p1.getZ(), p2.getZ());

        if (maxX - minX > MAX_SQUARE_SPAN) {
            maxX = minX + MAX_SQUARE_SPAN;
            truncated = true;
        }
        if (maxZ - minZ > MAX_SQUARE_SPAN) {
            maxZ = minZ + MAX_SQUARE_SPAN;
            truncated = true;
        }

        int baseY = p1.getY();
        int border = Math.max(1, state.getWidth());
        long spanX = (long) (maxX - minX) + 1L;
        long spanZ = (long) (maxZ - minZ) + 1L;
        boolean solidFill = state.isFilled() || (maxX - minX) < border * 2 || (maxZ - minZ) < border * 2;

        int colStride = 1;
        if (previewMode) {
            long estCols = solidFill
                    ? (spanX * spanZ)
                    : (2L * border * (spanX + spanZ) - 4L * border * border);
            double estBlocks = (double) Math.max(1L, estCols) * effectivePreviewLayers(height, true);
            if (estBlocks > maxBlocks) {
                colStride = Math.max(2, Math.min(6, (int) Math.ceil(Math.sqrt(estBlocks / maxBlocks))));
                sampled = true;
            }
        }

        int iterations = 0;

        if (solidFill) {
            outer:
            for (int x = minX; x <= maxX; x += colStride) {
                for (int z = minZ; z <= maxZ; z += colStride) {
                    if (++iterations > maxIterations) { truncated = true; break outer; }
                    int by = resolveTargetY(level, x, baseY, z, state, columnCache, unloaded, persistLock);
                    if (addExtrudedColumn(result, level, x, by, z, height, maxBlocks, previewMode)) { truncated = true; break outer; }
                    if (colStride > 1 && z < maxZ && z + colStride > maxZ) z = maxZ - colStride;
                }
                if (colStride > 1 && x < maxX && x + colStride > maxX) x = maxX - colStride;
            }
        } else {
            outer:
            for (int x = minX; x <= maxX; x += colStride) {
                boolean onSideWall = (x - minX < border) || (maxX - x < border);
                if (onSideWall) {
                    for (int z = minZ; z <= maxZ; z += colStride) {
                        if (++iterations > maxIterations) { truncated = true; break outer; }
                        int by = resolveTargetY(level, x, baseY, z, state, columnCache, unloaded, persistLock);
                        if (addExtrudedColumn(result, level, x, by, z, height, maxBlocks, previewMode)) { truncated = true; break outer; }
                        if (colStride > 1 && z < maxZ && z + colStride > maxZ) z = maxZ - colStride;
                    }
                } else {
                    for (int z = minZ; z < minZ + border; z += colStride) {
                        if (++iterations > maxIterations) { truncated = true; break outer; }
                        int by = resolveTargetY(level, x, baseY, z, state, columnCache, unloaded, persistLock);
                        if (addExtrudedColumn(result, level, x, by, z, height, maxBlocks, previewMode)) { truncated = true; break outer; }
                    }
                    for (int z = maxZ - border + 1; z <= maxZ; z += colStride) {
                        if (++iterations > maxIterations) { truncated = true; break outer; }
                        int by = resolveTargetY(level, x, baseY, z, state, columnCache, unloaded, persistLock);
                        if (addExtrudedColumn(result, level, x, by, z, height, maxBlocks, previewMode)) { truncated = true; break outer; }
                        if (colStride > 1 && z < maxZ && z + colStride > maxZ) z = maxZ - colStride;
                    }
                }
                if (colStride > 1 && x < maxX && x + colStride > maxX) x = maxX - colStride;
            }
        }
        return new ComputeResult(result, truncated, sampled, unloaded);
    }

    private static List<Vec3> sampleSplinePoints(List<BlockPos> pts, int curveOffset, int splineTension, boolean organicSway, long seed) {
        List<Vec3> samples = new ArrayList<>();
        if (pts.size() == 2) {
            Vec3 a = Vec3.atCenterOf(pts.get(0));
            Vec3 b = Vec3.atCenterOf(pts.get(1));
            double dist = a.distanceTo(b);
            int steps = Math.min(MAX_STEPS_PER_SEGMENT, Math.max(16, (int) Math.ceil(dist * 3.0)));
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

        double tension = splineTension / 100.0;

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
            int steps = Math.min(MAX_STEPS_PER_SEGMENT, Math.max(10, (int) Math.ceil(segDist * 3.0)));
            for (int s = 0; s <= steps; s++) {
                double t = (double) s / steps;
                samples.add(cardinalSpline(p0, p1, p2, p3, t, tension));
            }
        }
        return samples;
    }

    private static Vec3 cardinalSpline(Vec3 p0, Vec3 p1, Vec3 p2, Vec3 p3, double t, double s) {
        double t2 = t * t;
        double t3 = t2 * t;
        double h00 = 2.0 * t3 - 3.0 * t2 + 1.0;
        double h10 = t3 - 2.0 * t2 + t;
        double h01 = -2.0 * t3 + 3.0 * t2;
        double h11 = t3 - t2;

        double m1x = s * (p2.x - p0.x);
        double m1y = s * (p2.y - p0.y);
        double m1z = s * (p2.z - p0.z);

        double m2x = s * (p3.x - p1.x);
        double m2y = s * (p3.y - p1.y);
        double m2z = s * (p3.z - p1.z);

        double x = h00 * p1.x + h10 * m1x + h01 * p2.x + h11 * m2x;
        double y = h00 * p1.y + h10 * m1y + h01 * p2.y + h11 * m2y;
        double z = h00 * p1.z + h10 * m1z + h01 * p2.z + h11 * m2z;
        return new Vec3(x, y, z);
    }

    public static boolean isGroundBlock(BlockState state) {
        if (state.isAir() || !state.blocksMotion()) return false;
        if (state.is(BlockTags.LEAVES) || state.is(BlockTags.LOGS) || state.is(BlockTags.REPLACEABLE)) return false;
        return true;
    }

    /**
     * Terrain surface detection:
     * - Instant O(1) void column skip (0 block queries when heightmap is outside build height).
     * - Surface-first default (caveMode=false): when baseY is buried in solid rock of a hollow hill,
     *   prioritizes hill surface instead of snapping into hidden cave pockets; open-air under-roof & flat
     *   tunnel floors still stay under the roof.
     * - Cave/Under-Roof mode (caveMode=true): searches below topY even when ascending through cave rock steps.
     * - Bounded heightmap fallback (MAX_FALLBACK_DOWNSCAN = 128) with 1 getBlockState() per step.
     */
    public static int snapToSurfaceY(Level level, int x, int baseY, int z,
                                     boolean caveMode,
                                     Map<Long, Integer> lockedHeights,
                                     Map<Long, Integer> columnCache,
                                     Set<Long> unloadedChunks,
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

        int probeY = level.isOutsideBuildHeight(baseY) ? (level.isOutsideBuildHeight(64) ? 0 : 64) : baseY;
        BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos(x, probeY, z);
        if (!level.isLoaded(cursor)) {
            unloadedChunks.add(packXZ(x >> 4, z >> 4));
            return baseY;
        }

        int topY = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z) - 1;
        // Fast O(1) exit for void / completely empty columns (End void, skyblock) -> zero block queries
        if (level.isOutsideBuildHeight(topY)) {
            columnCache.put(key, baseY);
            if (persistLock) {
                lockedHeights.put(key, baseY);
            }
            return baseY;
        }

        int foundY = Integer.MIN_VALUE;

        // 1. Under-roof / cave branch when a solid roof exists above baseY
        if (baseY <= topY - 3) {
            boolean baseIsGround = !level.isOutsideBuildHeight(baseY)
                    && isGroundBlock(level.getBlockState(cursor.set(x, baseY, z)));
            boolean aboveBaseIsGround = !level.isOutsideBuildHeight(baseY + 1)
                    && isGroundBlock(level.getBlockState(cursor.set(x, baseY + 1, z)));

            if (baseIsGround && !aboveBaseIsGround) {
                // Already standing on an exposed under-roof floor (flat cave, tunnel, under-bridge)
                foundY = baseY;
            } else if (!baseIsGround || caveMode) {
                // Either baseY is in open cave/under-bridge air, OR player explicitly enabled Cave/Under-Roof mode.
                // When baseY is buried in solid rock with caveMode=false, skip this branch and prioritize surface (topY).
                int maxUp = !baseIsGround ? 16 : 24;
                int maxDown = !baseIsGround ? 48 : 6;
                int maxDist = Math.max(maxUp, maxDown);

                for (int dist = 1; dist <= maxDist; dist++) {
                    if (dist <= maxUp) {
                        int yUp = baseY + dist;
                        if (yUp < topY && !level.isOutsideBuildHeight(yUp)) {
                            boolean curG = isGroundBlock(level.getBlockState(cursor.set(x, yUp, z)));
                            if (curG) {
                                boolean aboveClear = level.isOutsideBuildHeight(yUp + 1)
                                        || !isGroundBlock(level.getBlockState(cursor.set(x, yUp + 1, z)));
                                if (aboveClear) {
                                    foundY = yUp;
                                    break;
                                }
                            }
                        }
                    }
                    if (dist <= maxDown) {
                        int yDown = baseY - dist;
                        if (!level.isOutsideBuildHeight(yDown)) {
                            boolean curG = isGroundBlock(level.getBlockState(cursor.set(x, yDown, z)));
                            if (curG) {
                                boolean aboveClear = level.isOutsideBuildHeight(yDown + 1)
                                        || !isGroundBlock(level.getBlockState(cursor.set(x, yDown + 1, z)));
                                if (aboveClear) {
                                    foundY = yDown;
                                    break;
                                }
                            }
                        }
                    }
                }
            }
        }

        // 2. Bounded Heightmap surface fallback (1 getBlockState per step, capped at MAX_FALLBACK_DOWNSCAN = 128)
        if (foundY == Integer.MIN_VALUE) {
            boolean aboveIsGround = false;
            for (int step = 0; step < MAX_FALLBACK_DOWNSCAN; step++) {
                int y = topY - step;
                if (level.isOutsideBuildHeight(y)) break;
                boolean curIsGround = isGroundBlock(level.getBlockState(cursor.set(x, y, z)));
                if (curIsGround && !aboveIsGround) {
                    foundY = y;
                    break;
                }
                aboveIsGround = curIsGround;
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
