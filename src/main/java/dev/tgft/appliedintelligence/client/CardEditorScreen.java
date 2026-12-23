package dev.tgft.appliedintelligence.client;

import static dev.tgft.appliedintelligence.client.TerminalExtension.*;
import static dev.tgft.appliedintelligence.client.TerminalUi.*;

import appeng.client.gui.AEBaseScreen;
import appeng.client.gui.Icon;
import appeng.client.gui.widgets.AE2Button;
import appeng.menu.me.common.MEStorageMenu;
import com.google.gson.*;
import dev.tgft.appliedintelligence.AppliedIntelligence;
import dev.tgft.appliedintelligence.BoundedJson;
import dev.tgft.appliedintelligence.Protocol;
import java.util.LinkedHashSet;
import java.util.Set;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.component.CustomData;

final class CardEditorScreen extends InventorySubScreen {
  private final boolean task;
  private static final int BODY_LIMIT = 8000;
  private NativeTextField name;
  private NativeMultilineField body;
  private AE2Button copy, save;
  private String nameDraft = "", bodyDraft = "";
  private int target = -1, savedSnapshotCount;
  private boolean skillsChanged;
  private final Set<Integer> skills = new LinkedHashSet<>();

  CardEditorScreen(AEBaseScreen<? extends MEStorageMenu> parent, boolean task) {
    super(parent, task ? "task_editor" : "skill_editor");
    this.task = task;
  }

  @Override
  protected void init() {
    super.init();
    sidebar(task);
    Protocol.ClientReceiver.receiver = this::receive;
    name = new NativeTextField(font, leftPos + 10, topPos + 35, WIDTH - 22, label("card_name"));
    name.setMaxLength(64);
    name.setValue(nameDraft);
    name.setResponder(
        value -> {
          nameDraft = value;
          edited();
        });
    addRenderableWidget(name);
    body =
        new NativeMultilineField(
            font,
            leftPos + 8,
            topPos + 59,
            WIDTH - 16,
            60,
            label(task ? "task_body" : "skill_body"));
    body.setCharacterLimit(BODY_LIMIT);
    body.setValue(bodyDraft);
    body.setValueListener(
        value -> {
          bodyDraft = value;
          edited();
        });
    addRenderableWidget(body);

    action(
        task ? 193 : 173,
        "new_card",
        () -> {
          target = -1;
          skills.clear();
          skillsChanged = false;
          savedSnapshotCount = 0;
          name.setValue("");
          body.setValue("");
          feedback("card_editor_hint", INFO);
          setFocused(name);
        });
    if (!task) copy = action(193, "card_copy", () -> save(true));
    save =
        addRenderableWidget(
            new PrimaryButton(
                leftPos + 175, topPos + 213, 71, 18, label("card_encode"), b -> save(false)));
  }

  private AE2Button action(int y, String key, Runnable action) {
    return addRenderableWidget(
        new AE2Button(leftPos + 175, topPos + y, 71, 18, label(key), b -> action.run()));
  }

  private void feedback(String key, int color) {
    status = label(key);
    statusColor = color;
  }

  private void edited() {
    if (statusColor != INFO) feedback("card_editor_hint", INFO);
  }

  @Override
  protected void updateBeforeRender() {
    super.updateBeforeRender();
    save.setMessage(label(target < 0 ? "card_encode" : "card_save"));
    if (copy != null) copy.active = target >= 0;
  }

  @Override
  public boolean mouseScrolled(double x, double y, double dx, double dy) {
    if (body.isMouseOver(x, y)) return body.mouseScrolled(x, y, dx, dy);
    return super.mouseScrolled(x, y, dx, dy);
  }

  private void save(boolean copy) {
    if (name.getValue().isBlank()) {
      feedback("card_name_required", ERROR);
      setFocused(name);
      return;
    }
    if (body.getValue().isBlank()) {
      feedback("invalid_text", ERROR);
      setFocused(body);
      return;
    }
    if (copy && target < 0) {
      feedback("select_skill", ERROR);
      return;
    }
    JsonObject data = new JsonObject();
    data.addProperty("name", name.getValue());
    data.addProperty("text", body.getValue());
    if (target >= 0) data.addProperty("slot", target);
    JsonArray selected = new JsonArray();
    for (int slot : skills) selected.add(slot);
    data.add("slots", selected);
    if (task && target >= 0 && !skillsChanged) data.addProperty("keep_skills", true);
    Protocol.send(task ? "encode" : copy ? "copy" : "skill", data);
  }

  @Override
  protected void slotClicked(Slot slot, int slotId, int button, ClickType type) {
    if (slot != null
        && button == 0
        && type == ClickType.PICKUP
        && menu.getCarried().isEmpty()
        && slot.container == menu.getPlayerInventory()) {
      var stack = slot.getItem();
      if (stack.is(task ? AppliedIntelligence.TASK.get() : AppliedIntelligence.SKILL.get())) {
        target = slot.getSlotIndex();
        var tag = stack.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY).copyTag();
        name.setValue(tag.getString("name"));
        body.setValue(tag.getString(task ? "prompt" : "skill"));
        if (task) {
          skills.clear();
          skillsChanged = false;
          try {
            savedSnapshotCount = BoundedJson.array(tag.getString("skills"), 24000, 1).size();
          } catch (RuntimeException ignored) {
            savedSnapshotCount = 0;
          }
        }
        status = label("editing_physical_card", stack.getHoverName());
        statusColor = INFO;
        return;
      }
      if (task && stack.is(AppliedIntelligence.SKILL.get())) {
        int index = slot.getSlotIndex();
        if (!skills.remove(index)) {
          if (skills.size() >= 9) {
            feedback("too_many_skills", ERROR);
            return;
          }
          skills.add(index);
        }
        skillsChanged = true;
        status = label("physical_skills_selected", skills.size());
        statusColor = INFO;
        return;
      }
    }
    super.slotClicked(slot, slotId, button, type);
  }

  @Override
  boolean selected(Slot slot) {
    return slot.getSlotIndex() == target || skills.contains(slot.getSlotIndex());
  }

  private void receive(String raw) {
    try {
      JsonObject value = JsonParser.parseString(raw).getAsJsonObject();
      if (value.has("error_key")) feedback(value.get("error_key").getAsString(), ERROR);
      if (value.has("message_key")) feedback("saved_physical_card", READY);
    } catch (RuntimeException e) {
      feedback("invalid_server_response", ERROR);
    }
  }

  @Override
  public void drawBG(GuiGraphics g, int x, int y, int mx, int my, float delta) {
    super.drawBG(g, x, y, mx, my, delta);
    Icon.SLOT_BACKGROUND.getBlitter().dest(x + BLANK_X - 1, y + BLANK_Y - 1).blit(g);
  }

  @Override
  public void drawFG(GuiGraphics g, int x, int y, int mx, int my) {
    super.drawFG(g, x, y, mx, my);
    header(
        g,
        font,
        0,
        0,
        WIDTH,
        title,
        label(target < 0 ? "card_create_mode" : "card_edit_mode").getString());
    g.drawString(font, label("card_name"), 8, 23, INK, false);
    g.drawString(font, label(task ? "task_body" : "skill_body"), 8, 49, INK, false);
    counter(g, font, WIDTH - 8, 49, bodyDraft.length(), BODY_LIMIT);
    var blank = label("physical_blank_input");
    g.drawString(font, blank, BLANK_X + 8 - font.width(blank) / 2, 144, INK, false);
    if (task) {
      boolean keeping = target >= 0 && !skillsChanged;
      var count =
          label(
              keeping ? "card_kept_skills" : "card_skill_count",
              keeping ? savedSnapshotCount : skills.size());
      g.drawString(font, count, 168 - font.width(count), 144, INFO, false);
    }
  }

  @Override
  public void render(GuiGraphics g, int mx, int my, float delta) {
    super.render(g, mx, my, delta);
    if (mx >= leftPos + 8 && mx < leftPos + 168 && my >= topPos + 141 && my < topPos + 154) {
      var hint =
          !task
              ? label("select_physical_skill")
              : target >= 0 && !skillsChanged
                  ? label("preserved_snapshots", savedSnapshotCount)
                  : label("card_pick_skills");
      drawTooltip(g, mx, my, java.util.List.of(hint));
    }
  }
}
