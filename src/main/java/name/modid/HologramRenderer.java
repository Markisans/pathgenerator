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
import java.util.Set;

public final class HologramRenderer {
    private static final double MAX_RENDER_DIST_SQ = 96.0 * 96.0;

    private HologramRenderer() {}

    public static void render(LevelRenderContext context, PathState state) {
        if (!state.isEnabled()) return;
        if (state.getPoints().isEmpty() && state.getCachedBlocks().isEmpty()) return;

        Minecraft mc = Minecraft.getInstance();
        Level level = mc.level;
        PoseStack poseStack = context.poseStack();
        MultiBufferSource consumers = context.bufferSource();
        if (level == null || poseStack == null || consumers == null) return;

        Vec3 cam = mc.gameRenderer.getMainCamera().position();
        poseStack.pushPose();
        poseStack.translate(-cam.x, -cam.y, -cam.z);

        VertexConsumer lines = consumers.getBuffer(RenderTypes.lines());
        HologramColor col = state.getColor();
        Set<BlockPos> blocks = state.getCachedBlocks();

        for (BlockPos pos : blocks) {
            double dx = pos.getX() + 0.5 - cam.x;
            double dy = pos.getY() + 0.5 - cam.y;
            double dz = pos.getZ() + 0.5 - cam.z;
            if (dx * dx + dy * dy + dz * dz > MAX_RENDER_DIST_SQ) continue;

            if (state.isHidePlacedBlocks() && !level.getBlockState(pos).isAir()) {
                continue;
            }

            if (state.isFollowTerrain()) {
                // Clean flat glowing tile on top of the ground block (easy to read, zero cage clutter)
                drawTopTile(poseStack, lines, pos, col.r, col.g, col.b, 0.92f);
            } else {
                // Full 3D wireframe cube for floating/flat structures
                drawWireBox(poseStack, lines, pos, 0.02f, col.r, col.g, col.b, 0.85f);
            }
        }

        // Control points (Poin 1 = Gold, Poin 2+ = Bright Green)
        List<BlockPos> pts = state.getPoints();
        for (int i = 0; i < pts.size(); i++) {
            BlockPos p = pts.get(i);
            if (i == 0) {
                drawWireBox(poseStack, lines, p, -0.02f, 1.0f, 0.85f, 0.1f, 1.0f);
            } else {
                drawWireBox(poseStack, lines, p, -0.02f, 0.25f, 1.0f, 0.35f, 1.0f);
            }
        }

        poseStack.popPose();
    }

    private static void drawTopTile(PoseStack stack, VertexConsumer consumer, BlockPos pos,
                                    float r, float g, float b, float a) {
        PoseStack.Pose pose = stack.last();
        Matrix4f mat = pose.pose();

        float x1 = pos.getX() + 0.04f;
        float z1 = pos.getZ() + 0.04f;
        float x2 = pos.getX() + 0.96f;
        float z2 = pos.getZ() + 0.96f;
        float y = pos.getY() + 1.02f;

        // Outer square on top of ground block
        line(mat, pose, consumer, x1, y, z1, x2, y, z1, r, g, b, a);
        line(mat, pose, consumer, x2, y, z1, x2, y, z2, r, g, b, a);
        line(mat, pose, consumer, x2, y, z2, x1, y, z2, r, g, b, a);
        line(mat, pose, consumer, x1, y, z2, x1, y, z1, r, g, b, a);

        // Subtle inner cross so every target block stands out clearly
        float cx1 = pos.getX() + 0.30f;
        float cz1 = pos.getZ() + 0.30f;
        float cx2 = pos.getX() + 0.70f;
        float cz2 = pos.getZ() + 0.70f;
        line(mat, pose, consumer, cx1, y, cz1, cx2, y, cz2, r, g, b, a * 0.65f);
        line(mat, pose, consumer, cx2, y, cz1, cx1, y, cz2, r, g, b, a * 0.65f);
    }

    private static void drawWireBox(PoseStack stack, VertexConsumer consumer, BlockPos pos,
                                    float inset, float r, float g, float b, float a) {
        PoseStack.Pose pose = stack.last();
        Matrix4f mat = pose.pose();

        float x1 = pos.getX() + inset;
        float y1 = pos.getY() + inset;
        float z1 = pos.getZ() + inset;
        float x2 = pos.getX() + 1.0f - inset;
        float y2 = pos.getY() + 1.0f - inset;
        float z2 = pos.getZ() + 1.0f - inset;

        // Bottom square
        line(mat, pose, consumer, x1, y1, z1, x2, y1, z1, r, g, b, a);
        line(mat, pose, consumer, x2, y1, z1, x2, y1, z2, r, g, b, a);
        line(mat, pose, consumer, x2, y1, z2, x1, y1, z2, r, g, b, a);
        line(mat, pose, consumer, x1, y1, z2, x1, y1, z1, r, g, b, a);

        // Top square
        line(mat, pose, consumer, x1, y2, z1, x2, y2, z1, r, g, b, a);
        line(mat, pose, consumer, x2, y2, z1, x2, y2, z2, r, g, b, a);
        line(mat, pose, consumer, x2, y2, z2, x1, y2, z2, r, g, b, a);
        line(mat, pose, consumer, x1, y2, z2, x1, y2, z1, r, g, b, a);

        // Vertical edges
        line(mat, pose, consumer, x1, y1, z1, x1, y2, z1, r, g, b, a);
        line(mat, pose, consumer, x2, y1, z1, x2, y2, z1, r, g, b, a);
        line(mat, pose, consumer, x2, y1, z2, x2, y2, z2, r, g, b, a);
        line(mat, pose, consumer, x1, y1, z2, x1, y2, z2, r, g, b, a);
    }

    private static void line(Matrix4f mat, PoseStack.Pose pose, VertexConsumer consumer,
                             float x1, float y1, float z1, float x2, float y2, float z2,
                             float r, float g, float b, float a) {
        float dx = x2 - x1;
        float dy = y2 - y1;
        float dz = z2 - z1;
        float len = (float) Math.sqrt(dx * dx + dy * dy + dz * dz);
        float nx = len > 1e-6f ? dx / len : 0.0f;
        float ny = len > 1e-6f ? dy / len : 1.0f;
        float nz = len > 1e-6f ? dz / len : 0.0f;

        consumer.addVertex(mat, x1, y1, z1).setColor(r, g, b, a).setNormal(pose, nx, ny, nz).setLineWidth(2.5f);
        consumer.addVertex(mat, x2, y2, z2).setColor(r, g, b, a).setNormal(pose, nx, ny, nz).setLineWidth(2.5f);
    }
}
