package dev.tgft.appliedintelligence.client;

import appeng.client.gui.widgets.AE2Button;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;

/** Shared details for the generated AE2 panels. All coordinates are in GUI pixels. */
final class TerminalUi {
  static final int INK = 0xff353449, MUTED = 0xff50536c, ACCENT = 0xff8eeaff;
  static final int INFO = 0xff305778, READY = 0xff20604d, ERROR = 0xff8a303e;
  static final int WARNING = 0xff784416;

  private TerminalUi() {}

  static final class PrimaryButton extends AE2Button {
    PrimaryButton(int x, int y, int width, int height, Component message, OnPress action) {
      super(x, y, width, height, message, action);
    }

    @Override
    protected void renderButtonText(GuiGraphics g, Font font, int padding, int color, int offset) {
      if (active) {
        int fill = isHoveredOrFocused() ? 0xff327599 : INFO;
        g.fill(getX() + 1, getY() + 1, getRight() - 1, getBottom() - 2, fill);
        g.fill(getX() + 1, getY() + 1, getRight() - 1, getY() + 2, ACCENT);
        color = 0xffffffff;
      }
      super.renderButtonText(g, font, padding, color, offset);
    }
  }

  static void fieldInterior(GuiGraphics g, int x, int y, int width, int height, boolean focused) {
    g.fill(x + 1, y + 1, x + width - 1, y + height - 1, focused ? 0xff35394f : 0xff50536c);
    if (focused) g.renderOutline(x, y, width, height, ACCENT);
  }

  static String fit(Font font, String text, int width) {
    if (font.width(text) <= width) return text;
    return font.plainSubstrByWidth(text, Math.max(0, width - font.width("…"))) + "…";
  }

  static void header(
      GuiGraphics g, Font font, int x, int y, int width, Component title, String detail) {
    g.fill(x + 5, y + 5, x + width - 5, y + 19, 0xff414258);
    g.fill(x + 5, y + 5, x + 7, y + 19, ACCENT);
    g.drawString(font, title, x + 11, y + 8, 0xfffafaff, false);
    String text = fit(font, detail, width - 30 - font.width(title));
    g.drawString(font, text, x + width - 10 - font.width(text), y + 8, ACCENT, false);
  }

  static void strip(GuiGraphics g, int x, int y, int width, int height, int color) {
    g.fill(x, y, x + width, y + height, 0x55ffffff);
    g.fill(x, y, x + 2, y + height, color);
  }

  static void counter(GuiGraphics g, Font font, int right, int y, int length, int limit) {
    String count = length + " / " + limit;
    g.drawString(font, count, right - font.width(count), y, length >= limit ? ERROR : MUTED, false);
  }
}
