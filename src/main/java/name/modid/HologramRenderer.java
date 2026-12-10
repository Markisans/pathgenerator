package name.modid;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;

import java.util.List;

/**
 * Renders Litematica-style translucent solid block overlays using two clean passes:
 *   Pass 1: RenderTypes.debugQuads() -> smooth semi-transparent colored glass faces (exposed faces only)
 *   Pass 2: RenderTypes.lines()      -> crisp exterior border outlines + live preview highlights
 *
 * Uses double-precision camera-relative subtraction before float conversion (zero jitter at far coordinates)
 * and reads precomputed RenderBlock bitmasks (zero BlockState queries / HashSet allocations per frame).
 */
public final class HologramRenderer {
    private HologramRenderer() {}

    public static void render(LevelRenderContext context, PathState state) {
        if (!state.isEnabled()) return;

        Minecraft mc = Minecraft.getInstance();
        Level level = mc.level;
        PoseStack poseStack = context.poseStack();
        MultiBufferSource consumers = context.bufferSource();
        if (level == null || poseStack == null || consumers == null) return;

        BlockPos previewTarget = state.getCachedPreviewTarget();
        List<PathState.RenderBlock> previewBlocks = state.getCachedPreviewRenderBlocks();
        List<PathState.RenderBlock> mainBlocks = state.getCachedRenderBlocks();
        List<BlockPos> pts = state.getActivePoints();

        if (pts.isEmpty() && mainBlocks.isEmpty() && previewBlocks.isEmpty() && previewTarget == null) {
            return;
        }

        Vec3 cam = mc.gameRenderer.getMainCamera().position();
        double camX = cam.x;
        double camY = cam.y;
        double camZ = cam.z;
        double maxDist = state.getRenderDistance();
        double maxDistSq = maxDist * maxDist;

        PoseStack.Pose pose = poseStack.last();
        Matrix4f mat = pose.pose();
        HologramColor col = state.getColor();

        float fillAlpha = state.getOpacity() / 100.0f;
        float previewAlpha = Math.max(0.10f, fillAlpha * 0.55f);

        // ============================================================
        // PASS 1: Solid Translucent Quads (Litematica-style ghost fill)
        // ============================================================
        VertexConsumer quads = consumers.getBuffer(RenderTypes.debugQuads());

        for (int i = 0; i < mainBlocks.size(); i++) {
            PathState.RenderBlock rb = mainBlocks.get(i);
            double dx = rb.x() + 0.5 - camX;
            double dy = rb.y() + 0.5 - camY;
            double dz = rb.z() + 0.5 - camZ;
            if (dx * dx + dy * dy + dz * dz > maxDistSq) continue;

            double expand = rb.inAir() ? 0.002 : 0.004;
            drawSolidFaces(mat, quads, rb.x(), rb.y(), rb.z(), camX, camY, camZ, expand,
                    col.r, col.g, col.b, fillAlpha, rb.faceMask());
        }

        for (int i = 0; i < previewBlocks.size(); i++) {
            PathState.RenderBlock rb = previewBlocks.get(i);
            double dx = rb.x() + 0.5 - camX;
            double dy = rb.y() + 0.5 - camY;
            double dz = rb.z() + 0.5 - camZ;
            if (dx * dx + dy * dy + dz * dz > maxDistSq) continue;

            double expand = rb.inAir() ? 0.002 : 0.004;
            drawSolidFaces(mat, quads, rb.x(), rb.y(), rb.z(), camX, camY, camZ, expand,
                    col.r, col.g, col.b, previewAlpha, rb.faceMask());
        }

        // Translucent fill for Control Points (Poin 1 = Gold, Poin 2+ = Bright Green)
        for (int i = 0; i < pts.size(); i++) {
            BlockPos p = pts.get(i);
            float r = (i == 0) ? 1.00f : 0.15f;
            float g = (i == 0) ? 0.82f : 0.95f;
            float b = (i == 0) ? 0.10f : 0.30f;
            int mask = PathState.FACE_UP;
            if (level.isOutsideBuildHeight(p.below()) || !level.isLoaded(p.below()) || !level.getBlockState(p.below()).blocksMotion()) mask |= PathState.FACE_DOWN;
            if (level.isOutsideBuildHeight(p.north()) || !level.isLoaded(p.north()) || !level.getBlockState(p.north()).blocksMotion()) mask |= PathState.FACE_NORTH;
            if (level.isOutsideBuildHeight(p.south()) || !level.isLoaded(p.south()) || !level.getBlockState(p.south()).blocksMotion()) mask |= PathState.FACE_SOUTH;
            if (level.isOutsideBuildHeight(p.west())  || !level.isLoaded(p.west())  || !level.getBlockState(p.west()).blocksMotion())  mask |= PathState.FACE_WEST;
            if (level.isOutsideBuildHeight(p.east())  || !level.isLoaded(p.east())  || !level.getBlockState(p.east()).blocksMotion())  mask |= PathState.FACE_EAST;

            drawSolidFaces(mat, quads, p.getX(), p.getY(), p.getZ(), camX, camY, camZ, 0.008,
                    r, g, b, Math.min(0.65f, fillAlpha + 0.08f), mask);
        }

        if (consumers instanceof MultiBufferSource.BufferSource bs) {
            bs.endBatch(RenderTypes.debugQuads());
        }

        // ============================================================
        // PASS 2: Crisp Thin Exterior Outlines (Litematica style)
        // ============================================================
        VertexConsumer lines = consumers.getBuffer(RenderTypes.lines());

        for (int i = 0; i < mainBlocks.size(); i++) {
            PathState.RenderBlock rb = mainBlocks.get(i);
            double dx = rb.x() + 0.5 - camX;
            double dy = rb.y() + 0.5 - camY;
            double dz = rb.z() + 0.5 - camZ;
            if (dx * dx + dy * dy + dz * dz > maxDistSq) continue;

            drawBlockOutlines(mat, pose, lines, rb, camX, camY, camZ, col.r, col.g, col.b, 0.95f);
        }

        for (int i = 0; i < previewBlocks.size(); i++) {
            PathState.RenderBlock rb = previewBlocks.get(i);
            double dx = rb.x() + 0.5 - camX;
            double dy = rb.y() + 0.5 - camY;
            double dz = rb.z() + 0.5 - camZ;
            if (dx * dx + dy * dy + dz * dz > maxDistSq) continue;

            drawBlockOutlines(mat, pose, lines, rb, camX, camY, camZ, col.r, col.g, col.b, 0.55f);
        }

        // Highlight hovered preview target block
        if (previewTarget != null) {
            drawFullBoxOutline(mat, pose, lines, previewTarget.getX(), previewTarget.getY(), previewTarget.getZ(),
                    camX, camY, camZ, 0.010, 0.85f, 1.00f, 0.85f, 0.90f, 2.0f);
        }

        // Crisp outlines for Control Points (currently selected point gets bright white highlight when 2+ points exist)
        int selIdx = state.getSelectedPointIndex();
        for (int i = 0; i < pts.size(); i++) {
            BlockPos p = pts.get(i);
            boolean isSelected = (pts.size() > 1 && i == selIdx);
            float r = isSelected ? 1.00f : ((i == 0) ? 1.00f : 0.20f);
            float g = isSelected ? 1.00f : ((i == 0) ? 0.88f : 1.00f);
            float b = isSelected ? 1.00f : ((i == 0) ? 0.15f : 0.35f);
            drawFullBoxOutline(mat, pose, lines, p.getX(), p.getY(), p.getZ(),
                    camX, camY, camZ, isSelected ? 0.014 : 0.009, r, g, b, 1.0f, isSelected ? 3.0f : 2.5f);
        }

        if (consumers instanceof MultiBufferSource.BufferSource bs) {
            bs.endBatch(RenderTypes.lines());
        }
    }

    private static void drawBlockOutlines(Matrix4f mat, PoseStack.Pose pose, VertexConsumer lines,
                                          PathState.RenderBlock rb, double camX, double camY, double camZ,
                                          float r, float g, float b, float maxAlpha) {
        double expand = rb.inAir() ? 0.002 : 0.004;
        float x1 = (float) (rb.x() - camX - expand);
        float y1 = (float) (rb.y() - camY - expand);
        float z1 = (float) (rb.z() - camZ - expand);
        float x2 = (float) (rb.x() + 1.0 - camX + expand);
        float y2 = (float) (rb.y() + 1.0 - camY + expand);
        float z2 = (float) (rb.z() + 1.0 - camZ + expand);

        int nb = rb.neighborMask();
        boolean hasUp = (nb & PathState.FACE_UP) != 0;
        boolean hasDown = (nb & PathState.FACE_DOWN) != 0;
        boolean hasNorth = (nb & PathState.FACE_NORTH) != 0;
        boolean hasSouth = (nb & PathState.FACE_SOUTH) != 0;
        boolean hasWest = (nb & PathState.FACE_WEST) != 0;
        boolean hasEast = (nb & PathState.FACE_EAST) != 0;

        if (!hasUp) {
            line(mat, pose, lines, x1, y2, z1, x2, y2, z1, r, g, b, hasNorth ? 0.25f * maxAlpha : maxAlpha, hasNorth ? 1.0f : 2.0f);
            line(mat, pose, lines, x2, y2, z1, x2, y2, z2, r, g, b, hasEast  ? 0.25f * maxAlpha : maxAlpha, hasEast  ? 1.0f : 2.0f);
            line(mat, pose, lines, x2, y2, z2, x1, y2, z2, r, g, b, hasSouth ? 0.25f * maxAlpha : maxAlpha, hasSouth ? 1.0f : 2.0f);
            line(mat, pose, lines, x1, y2, z2, x1, y2, z1, r, g, b, hasWest  ? 0.25f * maxAlpha : maxAlpha, hasWest  ? 1.0f : 2.0f);
        }

        if (rb.inAir()) {
            if (!hasDown) {
                if (!hasNorth) line(mat, pose, lines, x1, y1, z1, x2, y1, z1, r, g, b, 0.85f * maxAlpha, 1.5f);
                if (!hasEast)  line(mat, pose, lines, x2, y1, z1, x2, y1, z2, r, g, b, 0.85f * maxAlpha, 1.5f);
                if (!hasSouth) line(mat, pose, lines, x2, y1, z2, x1, y1, z2, r, g, b, 0.85f * maxAlpha, 1.5f);
                if (!hasWest)  line(mat, pose, lines, x1, y1, z2, x1, y1, z1, r, g, b, 0.85f * maxAlpha, 1.5f);
            }
            if (!hasNorth && !hasWest) line(mat, pose, lines, x1, y1, z1, x1, y2, z1, r, g, b, 0.85f * maxAlpha, 1.5f);
            if (!hasNorth && !hasEast) line(mat, pose, lines, x2, y1, z1, x2, y2, z1, r, g, b, 0.85f * maxAlpha, 1.5f);
            if (!hasSouth && !hasEast) line(mat, pose, lines, x2, y1, z2, x2, y2, z2, r, g, b, 0.85f * maxAlpha, 1.5f);
            if (!hasSouth && !hasWest) line(mat, pose, lines, x1, y1, z2, x1, y2, z2, r, g, b, 0.85f * maxAlpha, 1.5f);
        } else {
            int exp = rb.exposedMask();
            boolean expN = (exp & PathState.EXP_NORTH) != 0;
            boolean expS = (exp & PathState.EXP_SOUTH) != 0;
            boolean expW = (exp & PathState.EXP_WEST) != 0;
            boolean expE = (exp & PathState.EXP_EAST) != 0;
            if (expN || expW) line(mat, pose, lines, x1, y1, z1, x1, y2, z1, r, g, b, 0.85f * maxAlpha, 1.5f);
            if (expN || expE) line(mat, pose, lines, x2, y1, z1, x2, y2, z1, r, g, b, 0.85f * maxAlpha, 1.5f);
            if (expS || expE) line(mat, pose, lines, x2, y1, z2, x2, y2, z2, r, g, b, 0.85f * maxAlpha, 1.5f);
            if (expS || expW) line(mat, pose, lines, x1, y1, z2, x1, y2, z2, r, g, b, 0.85f * maxAlpha, 1.5f);
        }
    }

    private static void drawSolidFaces(Matrix4f mat, VertexConsumer quads,
                                       int bx, int by, int bz,
                                       double camX, double camY, double camZ, double expand,
                                       float r, float g, float b, float a, int faceMask) {
        if (faceMask == 0) return;

        float x1 = (float) (bx - camX - expand);
        float y1 = (float) (by - camY - expand);
        float z1 = (float) (bz - camZ - expand);
        float x2 = (float) (bx + 1.0 - camX + expand);
        float y2 = (float) (by + 1.0 - camY + expand);
        float z2 = (float) (bz + 1.0 - camZ + expand);

        if ((faceMask & PathState.FACE_UP) != 0) {
            quad(mat, quads, x1, y2, z1, x1, y2, z2, x2, y2, z2, x2, y2, z1, r, g, b, a);
        }
        if ((faceMask & PathState.FACE_DOWN) != 0) {
            quad(mat, quads, x1, y1, z1, x2, y1, z1, x2, y1, z2, x1, y1, z2, r * 0.60f, g * 0.60f, b * 0.60f, a);
        }
        if ((faceMask & PathState.FACE_NORTH) != 0) {
            quad(mat, quads, x1, y1, z1, x1, y2, z1, x2, y2, z1, x2, y1, z1, r * 0.85f, g * 0.85f, b * 0.85f, a);
        }
        if ((faceMask & PathState.FACE_SOUTH) != 0) {
            quad(mat, quads, x1, y1, z2, x2, y1, z2, x2, y2, z2, x1, y2, z2, r * 0.85f, g * 0.85f, b * 0.85f, a);
        }
        if ((faceMask & PathState.FACE_WEST) != 0) {
            quad(mat, quads, x1, y1, z1, x1, y1, z2, x1, y2, z2, x1, y2, z1, r * 0.72f, g * 0.72f, b * 0.72f, a);
        }
        if ((faceMask & PathState.FACE_EAST) != 0) {
            quad(mat, quads, x2, y1, z1, x2, y2, z1, x2, y2, z2, x2, y1, z2, r * 0.72f, g * 0.72f, b * 0.72f, a);
        }
    }

    private static void quad(Matrix4f mat, VertexConsumer consumer,
                             float x1, float y1, float z1,
                             float x2, float y2, float z2,
                             float x3, float y3, float z3,
                             float x4, float y4, float z4,
                             float r, float g, float b, float a) {
        consumer.addVertex(mat, x1, y1, z1).setColor(r, g, b, a);
        consumer.addVertex(mat, x2, y2, z2).setColor(r, g, b, a);
        consumer.addVertex(mat, x3, y3, z3).setColor(r, g, b, a);
        consumer.addVertex(mat, x4, y4, z4).setColor(r, g, b, a);
    }

    private static void drawFullBoxOutline(Matrix4f mat, PoseStack.Pose pose, VertexConsumer lines,
                                           int bx, int by, int bz,
                                           double camX, double camY, double camZ, double expand,
                                           float r, float g, float b, float a, float width) {
        float x1 = (float) (bx - camX - expand);
        float y1 = (float) (by - camY - expand);
        float z1 = (float) (bz - camZ - expand);
        float x2 = (float) (bx + 1.0 - camX + expand);
        float y2 = (float) (by + 1.0 - camY + expand);
        float z2 = (float) (bz + 1.0 - camZ + expand);

        line(mat, pose, lines, x1, y2, z1, x2, y2, z1, r, g, b, a, width);
        line(mat, pose, lines, x2, y2, z1, x2, y2, z2, r, g, b, a, width);
        line(mat, pose, lines, x2, y2, z2, x1, y2, z2, r, g, b, a, width);
        line(mat, pose, lines, x1, y2, z2, x1, y2, z1, r, g, b, a, width);

        line(mat, pose, lines, x1, y1, z1, x2, y1, z1, r, g, b, a, width);
        line(mat, pose, lines, x2, y1, z1, x2, y1, z2, r, g, b, a, width);
        line(mat, pose, lines, x2, y1, z2, x1, y1, z2, r, g, b, a, width);
        line(mat, pose, lines, x1, y1, z2, x1, y1, z1, r, g, b, a, width);

        line(mat, pose, lines, x1, y1, z1, x1, y2, z1, r, g, b, a, width);
        line(mat, pose, lines, x2, y1, z1, x2, y2, z1, r, g, b, a, width);
        line(mat, pose, lines, x2, y1, z2, x2, y2, z2, r, g, b, a, width);
        line(mat, pose, lines, x1, y1, z2, x1, y2, z2, r, g, b, a, width);
    }

    private static void line(Matrix4f mat, PoseStack.Pose pose, VertexConsumer consumer,
                             float x1, float y1, float z1, float x2, float y2, float z2,
                             float r, float g, float b, float a, float width) {
        float dx = x2 - x1;
        float dy = y2 - y1;
        float dz = z2 - z1;
        float len = (float) Math.sqrt(dx * dx + dy * dy + dz * dz);
        float nx = len > 1e-6f ? dx / len : 0.0f;
        float ny = len > 1e-6f ? dy / len : 1.0f;
        float nz = len > 1e-6f ? dz / len : 0.0f;

        consumer.addVertex(mat, x1, y1, z1).setColor(r, g, b, a).setNormal(pose, nx, ny, nz).setLineWidth(width);
        consumer.addVertex(mat, x2, y2, z2).setColor(r, g, b, a).setNormal(pose, nx, ny, nz).setLineWidth(width);
    }
}
