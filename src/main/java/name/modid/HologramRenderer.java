package name.modid;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.core.BlockPos;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Renders Litematica-style translucent solid block overlays using two clean passes:
 *   Pass 1: RenderTypes.debugQuads() -> smooth semi-transparent colored glass faces (exposed faces only)
 *   Pass 2: RenderTypes.lines()      -> crisp exterior border outlines + live preview highlights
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

        // Determine if Live Preview should show (holding Gold Nugget with Poin 1 set)
        BlockPos previewTarget = resolvePreviewTarget(mc, state);
        Set<BlockPos> previewRaw = previewTarget != null
                ? state.getOrComputePreview(previewTarget, level)
                : Set.of();

        if (state.getPoints().isEmpty() && state.getCachedBlocks().isEmpty() && previewRaw.isEmpty()) {
            return;
        }

        Vec3 cam = mc.gameRenderer.getMainCamera().position();
        double maxDist = state.getRenderDistance();
        double maxDistSq = maxDist * maxDist;

        poseStack.pushPose();
        poseStack.translate(-cam.x, -cam.y, -cam.z);

        PoseStack.Pose pose = poseStack.last();
        Matrix4f mat = pose.pose();
        HologramColor col = state.getColor();

        // Collect visible main blocks
        Set<BlockPos> visible = new HashSet<>();
        for (BlockPos pos : state.getCachedBlocks()) {
            double dx = pos.getX() + 0.5 - cam.x;
            double dy = pos.getY() + 0.5 - cam.y;
            double dz = pos.getZ() + 0.5 - cam.z;
            if (dx * dx + dy * dy + dz * dz > maxDistSq) continue;
            if (state.shouldHideBlock(level, pos)) continue;
            visible.add(pos);
        }

        // Collect visible preview blocks (excluding blocks already in main hologram)
        Set<BlockPos> previewVisible = new HashSet<>();
        if (!previewRaw.isEmpty()) {
            for (BlockPos pos : previewRaw) {
                if (visible.contains(pos)) continue;
                double dx = pos.getX() + 0.5 - cam.x;
                double dy = pos.getY() + 0.5 - cam.y;
                double dz = pos.getZ() + 0.5 - cam.z;
                if (dx * dx + dy * dy + dz * dz > maxDistSq) continue;
                previewVisible.add(pos);
            }
        }

        List<BlockPos> pts = state.getPoints();
        float fillAlpha = state.getOpacity() / 100.0f;
        float previewAlpha = Math.max(0.10f, fillAlpha * 0.55f);

        // ============================================================
        // PASS 1: Solid Translucent Quads (Litematica-style ghost fill)
        // ============================================================
        VertexConsumer quads = consumers.getBuffer(RenderTypes.debugQuads());

        for (BlockPos pos : visible) {
            boolean inAir = !level.getBlockState(pos).blocksMotion();
            float expand = inAir ? 0.002f : 0.004f;

            boolean showUp = !visible.contains(pos.above());
            boolean showDown = !visible.contains(pos.below());
            boolean showNorth = !visible.contains(pos.north());
            boolean showSouth = !visible.contains(pos.south());
            boolean showWest = !visible.contains(pos.west());
            boolean showEast = !visible.contains(pos.east());

            if (!inAir) {
                if (showDown && level.getBlockState(pos.below()).blocksMotion()) showDown = false;
                if (showNorth && level.getBlockState(pos.north()).blocksMotion()) showNorth = false;
                if (showSouth && level.getBlockState(pos.south()).blocksMotion()) showSouth = false;
                if (showWest && level.getBlockState(pos.west()).blocksMotion()) showWest = false;
                if (showEast && level.getBlockState(pos.east()).blocksMotion()) showEast = false;
            }

            drawSolidFaces(mat, quads, pos, expand, col.r, col.g, col.b, fillAlpha,
                    showUp, showDown, showNorth, showSouth, showWest, showEast);
        }

        // Softer translucent quads for Live Preview
        for (BlockPos pos : previewVisible) {
            boolean inAir = !level.getBlockState(pos).blocksMotion();
            float expand = inAir ? 0.002f : 0.004f;

            boolean showUp = !previewVisible.contains(pos.above()) && !visible.contains(pos.above());
            boolean showDown = !previewVisible.contains(pos.below()) && !visible.contains(pos.below());
            boolean showNorth = !previewVisible.contains(pos.north()) && !visible.contains(pos.north());
            boolean showSouth = !previewVisible.contains(pos.south()) && !visible.contains(pos.south());
            boolean showWest = !previewVisible.contains(pos.west()) && !visible.contains(pos.west());
            boolean showEast = !previewVisible.contains(pos.east()) && !visible.contains(pos.east());

            if (!inAir) {
                if (showDown && level.getBlockState(pos.below()).blocksMotion()) showDown = false;
                if (showNorth && level.getBlockState(pos.north()).blocksMotion()) showNorth = false;
                if (showSouth && level.getBlockState(pos.south()).blocksMotion()) showSouth = false;
                if (showWest && level.getBlockState(pos.west()).blocksMotion()) showWest = false;
                if (showEast && level.getBlockState(pos.east()).blocksMotion()) showEast = false;
            }

            drawSolidFaces(mat, quads, pos, expand, col.r, col.g, col.b, previewAlpha,
                    showUp, showDown, showNorth, showSouth, showWest, showEast);
        }

        // Translucent fill for Control Points (Poin 1 = Gold, Poin 2+ = Bright Green)
        for (int i = 0; i < pts.size(); i++) {
            BlockPos p = pts.get(i);
            float r = (i == 0) ? 1.00f : 0.15f;
            float g = (i == 0) ? 0.82f : 0.95f;
            float b = (i == 0) ? 0.10f : 0.30f;
            drawSolidFaces(mat, quads, p, 0.008f, r, g, b, Math.min(0.65f, fillAlpha + 0.08f),
                    true, !level.getBlockState(p.below()).blocksMotion(),
                    !level.getBlockState(p.north()).blocksMotion(),
                    !level.getBlockState(p.south()).blocksMotion(),
                    !level.getBlockState(p.west()).blocksMotion(),
                    !level.getBlockState(p.east()).blocksMotion());
        }

        if (consumers instanceof MultiBufferSource.BufferSource bs) {
            bs.endBatch(RenderTypes.debugQuads());
        }

        // ============================================================
        // PASS 2: Crisp Thin Exterior Outlines (Litematica style)
        // ============================================================
        VertexConsumer lines = consumers.getBuffer(RenderTypes.lines());

        for (BlockPos pos : visible) {
            drawBlockOutlines(mat, pose, lines, level, visible, pos, col.r, col.g, col.b, 0.95f);
        }

        for (BlockPos pos : previewVisible) {
            drawBlockOutlines(mat, pose, lines, level, previewVisible, pos, col.r, col.g, col.b, 0.55f);
        }

        // Highlight hovered preview target block in bright white-green
        if (previewTarget != null) {
            drawFullBoxOutline(mat, pose, lines, previewTarget, 0.010f, 0.85f, 1.00f, 0.85f, 0.90f, 2.0f);
        }

        // Crisp outlines for Control Points (Poin 1 = Gold, Poin 2+ = Bright Green)
        for (int i = 0; i < pts.size(); i++) {
            BlockPos p = pts.get(i);
            float r = (i == 0) ? 1.00f : 0.20f;
            float g = (i == 0) ? 0.88f : 1.00f;
            float b = (i == 0) ? 0.15f : 0.35f;
            drawFullBoxOutline(mat, pose, lines, p, 0.009f, r, g, b, 1.0f, 2.5f);
        }

        if (consumers instanceof MultiBufferSource.BufferSource bs) {
            bs.endBatch(RenderTypes.lines());
        }

        poseStack.popPose();
    }

    private static BlockPos resolvePreviewTarget(Minecraft mc, PathState state) {
        if (!state.isLivePreview() || mc.player == null || mc.level == null) return null;
        if (!mc.player.getMainHandItem().is(Items.GOLD_NUGGET)) return null;
        int ptCount = state.getPoints().size();
        if (ptCount == 0) return null;

        // If 1 point is set, always preview Poin 2 when aiming with Gold Nugget.
        // If 2+ points are already set in multi-point modes, only preview next segment while holding Sneak.
        if (ptCount >= 2) {
            if (!state.getMode().supportsMultiPoint() || !mc.player.isShiftKeyDown()) {
                return null;
            }
        }

        HitResult hit = mc.hitResult;
        if (hit instanceof BlockHitResult bhr && bhr.getType() == HitResult.Type.BLOCK) {
            return PathGeneratorClient.resolveTargetBlock(mc.level, bhr.getBlockPos());
        }
        return null;
    }

    private static void drawBlockOutlines(Matrix4f mat, PoseStack.Pose pose, VertexConsumer lines,
                                          Level level, Set<BlockPos> group, BlockPos pos,
                                          float r, float g, float b, float maxAlpha) {
        boolean inAir = !level.getBlockState(pos).blocksMotion();
        float expand = inAir ? 0.002f : 0.004f;

        boolean hasUp = group.contains(pos.above());
        boolean hasDown = group.contains(pos.below());
        boolean hasNorth = group.contains(pos.north());
        boolean hasSouth = group.contains(pos.south());
        boolean hasWest = group.contains(pos.west());
        boolean hasEast = group.contains(pos.east());

        float x1 = pos.getX() - expand;
        float y1 = pos.getY() - expand;
        float z1 = pos.getZ() - expand;
        float x2 = pos.getX() + 1.0f + expand;
        float y2 = pos.getY() + 1.0f + expand;
        float z2 = pos.getZ() + 1.0f + expand;

        if (!hasUp) {
            line(mat, pose, lines, x1, y2, z1, x2, y2, z1, r, g, b, hasNorth ? 0.25f * maxAlpha : maxAlpha, hasNorth ? 1.0f : 2.0f);
            line(mat, pose, lines, x2, y2, z1, x2, y2, z2, r, g, b, hasEast  ? 0.25f * maxAlpha : maxAlpha, hasEast  ? 1.0f : 2.0f);
            line(mat, pose, lines, x2, y2, z2, x1, y2, z2, r, g, b, hasSouth ? 0.25f * maxAlpha : maxAlpha, hasSouth ? 1.0f : 2.0f);
            line(mat, pose, lines, x1, y2, z2, x1, y2, z1, r, g, b, hasWest  ? 0.25f * maxAlpha : maxAlpha, hasWest  ? 1.0f : 2.0f);
        }

        if (inAir) {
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
            boolean expN = !hasNorth && !level.getBlockState(pos.north()).blocksMotion();
            boolean expS = !hasSouth && !level.getBlockState(pos.south()).blocksMotion();
            boolean expW = !hasWest  && !level.getBlockState(pos.west()).blocksMotion();
            boolean expE = !hasEast  && !level.getBlockState(pos.east()).blocksMotion();
            if (expN || expW) line(mat, pose, lines, x1, y1, z1, x1, y2, z1, r, g, b, 0.85f * maxAlpha, 1.5f);
            if (expN || expE) line(mat, pose, lines, x2, y1, z1, x2, y2, z1, r, g, b, 0.85f * maxAlpha, 1.5f);
            if (expS || expE) line(mat, pose, lines, x2, y1, z2, x2, y2, z2, r, g, b, 0.85f * maxAlpha, 1.5f);
            if (expS || expW) line(mat, pose, lines, x1, y1, z2, x1, y2, z2, r, g, b, 0.85f * maxAlpha, 1.5f);
        }
    }

    private static void drawSolidFaces(Matrix4f mat, VertexConsumer quads, BlockPos pos, float expand,
                                       float r, float g, float b, float a,
                                       boolean up, boolean down, boolean north, boolean south, boolean west, boolean east) {
        float x1 = pos.getX() - expand;
        float y1 = pos.getY() - expand;
        float z1 = pos.getZ() - expand;
        float x2 = pos.getX() + 1.0f + expand;
        float y2 = pos.getY() + 1.0f + expand;
        float z2 = pos.getZ() + 1.0f + expand;

        if (up) {
            quad(mat, quads, x1, y2, z1, x1, y2, z2, x2, y2, z2, x2, y2, z1, r, g, b, a);
        }
        if (down) {
            quad(mat, quads, x1, y1, z1, x2, y1, z1, x2, y1, z2, x1, y1, z2, r * 0.60f, g * 0.60f, b * 0.60f, a);
        }
        if (north) {
            quad(mat, quads, x1, y1, z1, x1, y2, z1, x2, y2, z1, x2, y1, z1, r * 0.85f, g * 0.85f, b * 0.85f, a);
        }
        if (south) {
            quad(mat, quads, x1, y1, z2, x2, y1, z2, x2, y2, z2, x1, y2, z2, r * 0.85f, g * 0.85f, b * 0.85f, a);
        }
        if (west) {
            quad(mat, quads, x1, y1, z1, x1, y1, z2, x1, y2, z2, x1, y2, z1, r * 0.72f, g * 0.72f, b * 0.72f, a);
        }
        if (east) {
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
                                           BlockPos pos, float expand,
                                           float r, float g, float b, float a, float width) {
        float x1 = pos.getX() - expand;
        float y1 = pos.getY() - expand;
        float z1 = pos.getZ() - expand;
        float x2 = pos.getX() + 1.0f + expand;
        float y2 = pos.getY() + 1.0f + expand;
        float z2 = pos.getZ() + 1.0f + expand;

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
