package name.modid;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;

public final class HudOverlay {
    private HudOverlay() {}

    public static void render(GuiGraphicsExtractor graphics, PathState state) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.options.hideGui) return;

        PathState.HudPosition hudPos = state.getHudPosition();
        if (hudPos == PathState.HudPosition.HIDDEN) return;

        long sinceToggle = System.currentTimeMillis() - state.getLastToggleTimeMs();
        boolean recentlyToggledOff = !state.isEnabled() && sinceToggle < 3500L;
        if (!state.isEnabled() && !recentlyToggledOff) return;

        Font font = mc.font;
        int screenW = graphics.guiWidth();
        int screenH = graphics.guiHeight();

        String text;
        int borderColor;
        if (state.isEnabled()) {
            int pts = state.getActivePointCount();
            int visible = state.getCachedVisibleCount();
            String stackText = PathState.formatBlocksWithStacks(visible);
            String sizeInfo = state.getHeight() > 1
                    ? String.format("W:%d H:%d", state.getWidth(), state.getHeight())
                    : String.format("W:%d", state.getWidth());
            String layerInfo = switch (state.getLayerMode()) {
                case ALL -> "";
                case SINGLE -> " | Y:" + state.getActiveLayerY();
                case BELOW_EQUAL -> " | Y<=" + state.getActiveLayerY();
            };
            String previewTag = "";
            if (state.isPreviewTruncated()) {
                previewTag = " | Preview (MAX)";
            } else if (state.isPreviewSampled()) {
                previewTag = " | Preview (Ringkas)";
            }
            text = String.format("PathGen: ON | %s | %s%s | Poin:%d | Sisa: %s%s%s",
                    state.getMode().getDisplayName(), sizeInfo, layerInfo, pts, stackText,
                    state.isTruncated() ? " (MAX)" : "", previewTag);
            borderColor = state.getColor().argb;
        } else {
            text = "PathGen: OFF  (Tekan J untuk mengaktifkan)";
            borderColor = 0xFFFF5555;
        }

        int textW = font.width(text);
        int padX = 6;
        int boxW = textW + padX * 2;
        int boxH = 14;

        int x = (screenW - boxW) / 2;
        int y = 6;
        switch (hudPos) {
            case TOP_LEFT -> {
                x = 6;
                y = 6;
            }
            case TOP_RIGHT -> {
                x = Math.max(6, screenW - boxW - 6);
                y = 6;
            }
            case ABOVE_HOTBAR -> {
                x = (screenW - boxW) / 2;
                y = Math.max(6, screenH - 74);
            }
            default -> {
                x = (screenW - boxW) / 2;
                y = 6;
            }
        }

        graphics.fill(x, y, x + boxW, y + boxH, 0xB80E1626);
        graphics.fill(x, y, x + boxW, y + 1, borderColor);
        graphics.fill(x, y + boxH - 1, x + boxW, y + boxH, borderColor);
        graphics.text(font, Component.literal(text), x + padX, y + 3, 0xFFFFFFFF, true);
    }
}
