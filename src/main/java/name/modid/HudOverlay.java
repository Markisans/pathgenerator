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

        long sinceToggle = System.currentTimeMillis() - state.getLastToggleTimeMs();
        boolean recentlyToggledOff = !state.isEnabled() && sinceToggle < 3500L;
        if (!state.isEnabled() && !recentlyToggledOff) return;

        Font font = mc.font;
        int screenW = graphics.guiWidth();
        int screenH = graphics.guiHeight();

        String text;
        int borderColor;
        if (state.isEnabled()) {
            int pts = state.getPoints().size();
            int visible = state.countVisibleBlocks(mc.level);
            String stackText = PathState.formatBlocksWithStacks(visible);
            String sizeInfo = state.getHeight() > 1
                    ? String.format("W:%d H:%d", state.getWidth(), state.getHeight())
                    : String.format("W:%d", state.getWidth());
            text = String.format("PathGen: ON | %s | %s | Poin:%d | Sisa: %s",
                    state.getMode().getDisplayName(), sizeInfo, pts, stackText);
            borderColor = state.getColor().argb;
        } else {
            text = "PathGen: OFF  (Tekan G untuk mengaktifkan)";
            borderColor = 0xFFFF5555;
        }

        int textW = font.width(text);
        int padX = 6;
        int boxW = textW + padX * 2;
        int boxH = 14;
        int x = (screenW - boxW) / 2;
        int y = screenH - 56;

        graphics.fill(x, y, x + boxW, y + boxH, 0xB80E1626);
        graphics.fill(x, y, x + boxW, y + 1, borderColor);
        graphics.fill(x, y + boxH - 1, x + boxW, y + boxH, borderColor);
        graphics.text(font, Component.literal(text), x + padX, y + 3, 0xFFFFFFFF, true);
    }
}
