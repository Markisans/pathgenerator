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

import java.util.HashSet;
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

        // Collect visible ghost blocks first so adjacent faces can be culled cleanly (like Litematica)
        Set<BlockPos> visible = new HashSet<>();
        for (BlockPos pos : state.getCachedBlocks()) {
            double dx = pos.getX() + 0.5 - cam.x;
            double dy = pos.getY() + 0.5 - cam.y;
            double dz = pos.getZ() + 0.5 - cam.z;
            if (dx * dx + dy * dy + dz * dz > MAX_RENDER_DIST_SQ) continue;
            if (state.shouldHideBlock(level, pos)) continue;
            visible.add(pos);
        }

        // Render Litematica-style 3D translucent ghost blocks (exposed faces only + crisp outer borders)
        for (BlockPos pos : visible) {
            boolean showUp = !visible.contains(pos.above());
            boolean showDown = !visible.contains(pos.below());
            boolean showNorth = !visible.contains(pos.north());
            boolean showSouth = !visible.contains(pos.south());
            boolean showWest = !visible.contains(pos.west());
            boolean showEast = !visible.contains(pos.east());

            drawGhostBlock(poseStack, lines, pos, col.r, col.g, col.b,
                    showUp, showDown, showNorth, showSouth, showWest, showEast);
        }

        // Render Control Points hugging the exact clicked block (Poin 1 = Gold, Poin 2+ = Bright Green)
        List<BlockPos> pts = state.getPoints();
        for (int i = 0; i < pts.size(); i++) {
            BlockPos p = pts.get(i);
            float r = (i == 0) ? 1.0f : 0.20f;
            float g = (i == 0) ? 0.85f : 1.0f;
            float b = (i == 0) ? 0.10f : 0.35f;
            drawControlPointBlock(poseStack, lines, p, r, g, b);
        }

        poseStack.popPose();
    }

    private static void drawGhostBlock(PoseStack stack, VertexConsumer consumer, BlockPos pos,
                                       float r, float g, float b,
                                       boolean up, boolean down, boolean north, boolean south, boolean west, boolean east) {
        PoseStack.Pose pose = stack.last();
        Matrix4f mat = pose.pose();

        // Slight expansion (-0.002f) prevents Z-fighting with adjacent ground blocks
        float x1 = pos.getX() - 0.002f;
        float y1 = pos.getY() - 0.002f;
        float z1 = pos.getZ() - 0.002f;
        float x2 = pos.getX() + 1.002f;
        float y2 = pos.getY() + 1.002f;
        float z2 = pos.getZ() + 1.002f;

        float edgeA = 0.95f;
        float fillA = 0.30f;

        // Top face (Y+)
        if (up) {
            quadOutline(mat, pose, consumer, x1, y2, z1, x2, y2, z1, x2, y2, z2, x1, y2, z2, r, g, b, edgeA);
            shadeTopBottom(mat, pose, consumer, x1, x2, z1, z2, y2, r, g, b, fillA);
        }
        // Bottom face (Y-)
        if (down) {
            quadOutline(mat, pose, consumer, x1, y1, z1, x2, y1, z1, x2, y1, z2, x1, y1, z2, r, g, b, edgeA * 0.8f);
            shadeTopBottom(mat, pose, consumer, x1, x2, z1, z2, y1, r, g, b, fillA * 0.7f);
        }
        // North face (Z-)
        if (north) {
            quadOutline(mat, pose, consumer, x1, y1, z1, x2, y1, z1, x2, y2, z1, x1, y2, z1, r, g, b, edgeA);
            shadeNorthSouth(mat, pose, consumer, x1, x2, y1, y2, z1, r, g, b, fillA);
        }
        // South face (Z+)
        if (south) {
            quadOutline(mat, pose, consumer, x1, y1, z2, x2, y1, z2, x2, y2, z2, x1, y2, z2, r, g, b, edgeA);
            shadeNorthSouth(mat, pose, consumer, x1, x2, y1, y2, z2, r, g, b, fillA);
        }
        // West face (X-)
        if (west) {
            quadOutline(mat, pose, consumer, x1, y1, z1, x1, y1, z2, x1, y2, z2, x1, y2, z1, r, g, b, edgeA);
            shadeWestEast(mat, pose, consumer, z1, z2, y1, y2, x1, r, g, b, fillA);
        }
        // East face (X+)
        if (east) {
            quadOutline(mat, pose, consumer, x2, y1, z1, x2, y1, z2, x2, y2, z2, x2, y2, z1, r, g, b, edgeA);
            shadeWestEast(mat, pose, consumer, z1, z2, y1, y2, x2, r, g, b, fillA);
        }
    }

    private static void drawControlPointBlock(PoseStack stack, VertexConsumer consumer, BlockPos pos,
                                              float r, float g, float b) {
        PoseStack.Pose pose = stack.last();
        Matrix4f mat = pose.pose();

        float x1 = pos.getX() - 0.006f;
        float y1 = pos.getY() - 0.006f;
        float z1 = pos.getZ() - 0.006f;
        float x2 = pos.getX() + 1.006f;
        float y2 = pos.getY() + 1.006f;
        float z2 = pos.getZ() + 1.006f;

        // Crisp 3D highlight box + top cross hugging the exact marked block
        quadOutline(mat, pose, consumer, x1, y2, z1, x2, y2, z1, x2, y2, z2, x1, y2, z2, r, g, b, 1.0f);
        quadOutline(mat, pose, consumer, x1, y1, z1, x2, y1, z1, x2, y1, z2, x1, y1, z2, r, g, b, 1.0f);
        line(mat, pose, consumer, x1, y1, z1, x1, y2, z1, r, g, b, 1.0f, 2.5f);
        line(mat, pose, consumer, x2, y1, z1, x2, y2, z1, r, g, b, 1.0f, 2.5f);
        line(mat, pose, consumer, x2, y1, z2, x2, y2, z2, r, g, b, 1.0f, 2.5f);
        line(mat, pose, consumer, x1, y1, z2, x1, y2, z2, r, g, b, 1.0f, 2.5f);

        // Top X marker
        line(mat, pose, consumer, x1, y2, z1, x2, y2, z2, r, g, b, 0.9f, 2.5f);
        line(mat, pose, consumer, x2, y2, z1, x1, y2, z2, r, g, b, 0.9f, 2.5f);
    }

    private static void quadOutline(Matrix4f mat, PoseStack.Pose pose, VertexConsumer c,
                                    float ax, float ay, float az,
                                    float bx, float by, float bz,
                                    float cx, float cy, float cz,
                                    float dx, float dy, float dz,
                                    float r, float g, float b, float a) {
        line(mat, pose, c, ax, ay, az, bx, by, bz, r, g, b, a, 2.0f);
        line(mat, pose, c, bx, by, bz, cx, cy, cz, r, g, b, a, 2.0f);
        line(mat, pose, c, cx, cy, cz, dx, dy, dz, r, g, b, a, 2.0f);
        line(mat, pose, c, dx, dy, dz, ax, ay, az, r, g, b, a, 2.0f);
    }

    private static void shadeTopBottom(Matrix4f mat, PoseStack.Pose pose, VertexConsumer c,
                                       float x1, float x2, float z1, float z2, float y,
                                       float r, float g, float b, float a) {
        for (int i = 1; i <= 4; i++) {
            float t = i / 5.0f;
            float z = z1 + (z2 - z1) * t;
            line(mat, pose, c, x1, y, z, x2, y, z, r, g, b, a, 4.0f);
        }
    }

    private static void shadeNorthSouth(Matrix4f mat, PoseStack.Pose pose, VertexConsumer c,
                                        float x1, float x2, float y1, float y2, float z,
                                        float r, float g, float b, float a) {
        for (int i = 1; i <= 4; i++) {
            float t = i / 5.0f;
            float y = y1 + (y2 - y1) * t;
            line(mat, pose, c, x1, y, z, x2, y, z, r, g, b, a, 4.0f);
        }
    }

    private static void shadeWestEast(Matrix4f mat, PoseStack.Pose pose, VertexConsumer c,
                                      float z1, float z2, float y1, float y2, float x,
                                      float r, float g, float b, float a) {
        for (int i = 1; i <= 4; i++) {
            float t = i / 5.0f;
            float y = y1 + (y2 - y1) * t;
            line(mat, pose, c, x, y, z1, x, y, z2, r, g, b, a, 4.0f);
        }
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
