package dev.tgft.appliedintelligence.client;

import static dev.tgft.appliedintelligence.client.TerminalExtension.*;
import static dev.tgft.appliedintelligence.client.TerminalUi.*;

import appeng.client.Point;
import appeng.client.gui.AEBaseScreen;
import appeng.client.gui.Icon;
import appeng.client.gui.style.ScreenStyle;
import appeng.client.gui.widgets.AE2Button;
import appeng.client.gui.widgets.Scrollbar;
import appeng.menu.me.crafting.CraftingStatusMenu;
import com.google.gson.*;
import dev.tgft.appliedintelligence.Protocol;
import dev.tgft.appliedintelligence.local.AgentQuestion;
import java.util.*;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.network.chat.Component;

/** An AE2 generated dialog on the same open crafting menu. Closing it never answers a question. */
final class AgentQuestionScreen extends AEBaseScreen<CraftingStatusMenu> {
  private static final int WIDTH = 248, HEIGHT = 238;
  private final AgentCraftingStatusScreen parent;
  private final String jobId;
  private final AgentQuestion request;
  private final Map<String, String> drafts = new LinkedHashMap<>();
  private final Scrollbar bodyScroll, optionScroll;
  private final List<AE2Button> options = new ArrayList<>();
  private List<net.minecraft.util.FormattedCharSequence> questionLines;
  private NativeMultilineField answer;
  private AE2Button previous, next, submit;
  private int page, remaining;
  private long nextPoll, sentAt;
  private boolean sending, expired, offline;
  private Component status = Component.empty();

  AgentQuestionScreen(AgentCraftingStatusScreen parent, String jobId, AgentQuestion request) {
    super(
        parent.getMenu(),
        parent.getMenu().getPlayerInventory(),
        label("question_title"),
        style(parent));
    this.parent = parent;
    this.jobId = jobId;
    this.request = request;
    bodyScroll = widgets.addScrollBar("questionBodyScroll", Scrollbar.BIG);
    optionScroll = widgets.addScrollBar("questionOptionScroll", Scrollbar.BIG);
    bodyScroll.setCaptureMouseWheel(false);
    optionScroll.setCaptureMouseWheel(false);
  }

  private static ScreenStyle style(AgentCraftingStatusScreen parent) {
    var json = UiStyles.COPY.toJsonTree(parent.getStyle()).getAsJsonObject();
    for (String key : List.of("background", "terminalStyle", "helpTopic")) json.remove(key);
    var background = new JsonObject();
    background.addProperty("width", WIDTH);
    background.addProperty("height", HEIGHT);
    json.add("generatedBackground", background);
    json.add("slots", new JsonObject());
    json.add("text", new JsonObject());
    var widgets = new JsonObject();
    var toolbar = new JsonObject();
    toolbar.addProperty("left", 0);
    toolbar.addProperty("top", 4);
    widgets.add("verticalToolbar", toolbar);
    for (String[] values :
        List.of(
            new String[] {"questionBodyScroll", "38", "50"},
            new String[] {"questionOptionScroll", "92", "57"})) {
      var widget = new JsonObject();
      widget.addProperty("left", 228);
      widget.addProperty("top", Integer.parseInt(values[1]));
      widget.addProperty("height", Integer.parseInt(values[2]));
      widgets.add(values[0], widget);
    }
    json.add("widgets", widgets);
    return UiStyles.COPY.fromJson(json, ScreenStyle.class);
  }

  private AgentQuestion.Question current() {
    return request.questions().get(page);
  }

  @Override
  protected void init() {
    super.init();
    Protocol.ClientReceiver.receiver = this::receive;
    addRenderableWidget(
        tab(Icon.BACK, "back", leftPos + WIDTH - 2, topPos + 1, false, this::onClose));
    options.clear();
    for (int i = 0; i < 3; i++) {
      final int slot = i;
      var button =
          new AE2Button(
              leftPos + 8,
              topPos + 92 + i * 20,
              218,
              18,
              Component.empty(),
              b -> {
                int index = optionScroll.getCurrentScroll() + slot;
                if (index < current().options().size())
                  answer.setValue(current().options().get(index).label());
              });
      options.add(addRenderableWidget(button));
    }
    answer =
        new NativeMultilineField(
            font, leftPos + 8, topPos + 165, WIDTH - 16, 26, label("question_answer"));
    answer.setCharacterLimit(2000);
    resetScroll();
    answer.setValue(drafts.getOrDefault(current().id(), ""));
    answer.setValueListener(
        text -> {
          drafts.put(current().id(), text);
          if (!expired && !sending) status = Component.empty();
        });
    addRenderableWidget(answer);
    previous =
        addRenderableWidget(
            new AE2Button(
                leftPos + 8,
                topPos + 214,
                54,
                18,
                label("question_previous"),
                b -> changePage(-1)));
    next =
        addRenderableWidget(
            new AE2Button(
                leftPos + 66, topPos + 214, 54, 18, label("question_next"), b -> changePage(1)));
    submit =
        addRenderableWidget(
            new PrimaryButton(
                leftPos + 142, topPos + 214, 98, 18, label("question_send"), b -> send()));
    nextPoll = 0;
  }

  private int bodyRows() {
    return current().options().isEmpty() ? 8 : 5;
  }

  private void resetScroll() {
    questionLines = font.split(Component.literal(current().question()), 216);
    int extra =
        current().options().isEmpty()
            ? 30 + (bodyRows() - Math.clamp(questionLines.size(), 3, bodyRows())) * 10
            : (3 - Math.min(3, current().options().size())) * 20;
    answer.setY(topPos + 165 - extra);
    answer.setHeight(26 + extra);
    bodyScroll.setHeight(bodyRows() * 10);
    bodyScroll.setVisible(questionLines.size() > bodyRows());
    optionScroll.setVisible(current().options().size() > options.size());
    bodyScroll.setRange(0, Math.max(0, questionLines.size() - bodyRows()), 1);
    bodyScroll.setCurrentScroll(0);
    optionScroll.setRange(0, Math.max(0, current().options().size() - 3), 1);
    optionScroll.setCurrentScroll(0);
  }

  private void changePage(int delta) {
    if (page + delta < 0 || page + delta >= request.questions().size()) return;
    page += delta;
    resetScroll();
    answer.setValue(drafts.getOrDefault(current().id(), ""));
  }

  private void send() {
    var values = new JsonObject();
    for (var q : request.questions()) values.addProperty(q.id(), drafts.getOrDefault(q.id(), ""));
    var data = new JsonObject();
    data.addProperty("id", jobId);
    data.addProperty("request", request.request());
    data.add("answers", values);
    sending = true;
    sentAt = System.currentTimeMillis();
    status = label("question_sending");
    Protocol.send("answer_job", data);
  }

  private void receive(String raw) {
    try {
      var value = JsonParser.parseString(raw).getAsJsonObject();
      if (value.has("answer_ack")
          && request.request().equals(value.get("answer_ack").getAsString())) {
        onClose();
        return;
      }
      if (value.has("error_key")) {
        sending = false;
        status = label(value.get("error_key").getAsString());
        if (value.get("error_key").getAsString().equals("question_expired")) expired = true;
      }
      if (value.has("agent_disconnected")) offline = value.get("agent_disconnected").getAsBoolean();
      if (value.has("selected_job")) {
        var job = value.getAsJsonObject("selected_job");
        if (job.has("answered_request")
            && request.request().equals(job.get("answered_request").getAsString())) {
          onClose();
          return;
        }
        if (jobId.equals(job.get("id").getAsString())
            && (!job.has("question")
                || job.get("question").isJsonNull()
                || !request
                    .request()
                    .equals(job.getAsJsonObject("question").get("request").getAsString()))) {
          expired = true;
          status = label("question_expired");
        }
      }
    } catch (RuntimeException e) {
      status = label("invalid_server_response");
    }
  }

  @Override
  public void containerTick() {
    super.containerTick();
    long now = System.currentTimeMillis();
    if (sending && !expired && now - sentAt > 10000) {
      sending = false;
      status = label("question_retry");
    }
    if (now >= nextPoll) {
      nextPoll = now + 1500;
      var query = new JsonObject();
      query.addProperty("job", jobId);
      query.addProperty("progress_only", true);
      Protocol.send("status_jobs", query);
    }
  }

  @Override
  protected void updateBeforeRender() {
    super.updateBeforeRender();
    previous.active = page > 0;
    next.active = page + 1 < request.questions().size();
    previous.visible = next.visible = request.questions().size() > 1;
    remaining =
        (int)
            request.questions().stream()
                .filter(q -> drafts.getOrDefault(q.id(), "").isBlank())
                .count();
    submit.active = !expired && !sending && !offline && remaining == 0;
    answer.active = !expired && !sending;
    if (!answer.active) answer.setFocused(false);
    for (int i = 0; i < options.size(); i++) {
      int index = optionScroll.getCurrentScroll() + i;
      var button = options.get(i);
      button.visible = index < current().options().size();
      button.active = !expired && !sending;
      if (button.visible) {
        var option = current().options().get(index);
        boolean selected = option.label().equals(answer.getValue());
        button.setMessage(
            Component.literal((selected ? "● " : "") + fit(font, option.label(), 192)));
        button.setTooltip(
            Tooltip.create(Component.literal(option.label() + "\n" + option.description())));
      }
    }
  }

  @Override
  public void drawFG(GuiGraphics g, int x, int y, int mx, int my) {
    int total = request.questions().size();
    header(g, font, 0, 0, WIDTH, title, (page + 1) + " / " + total);
    for (int i = 0; i < total; i++) {
      boolean done = !drafts.getOrDefault(request.questions().get(i).id(), "").isBlank();
      int start = 5 + i * (WIDTH - 8) / total;
      int end = 3 + (i + 1) * (WIDTH - 8) / total;
      g.fill(start, 19, end, 21, i == page ? ACCENT : done ? READY : 0xff9699af);
    }
    g.drawString(font, fit(font, current().header(), WIDTH - 16), 8, 26, INFO, false);

    int start = bodyScroll.getCurrentScroll();
    for (int i = start; i < Math.min(questionLines.size(), start + bodyRows()); i++)
      g.drawString(font, questionLines.get(i), 8, 38 + (i - start) * 10, INK, false);
    int labelY = answer.getY() - topPos - 11;
    g.drawString(font, label("question_answer"), 8, labelY, INK, false);
    counter(g, font, WIDTH - 8, labelY, answer.getValue().length(), 2000);
    var message = offline ? label("connection_lost") : status;
    int color = sending ? INFO : ERROR;
    if (message.getString().isBlank()) {
      message = remaining == 0 ? label("question_ready") : label("question_remaining", remaining);
      color = remaining == 0 ? READY : INFO;
    }
    strip(g, 8, 194, WIDTH - 16, 16, color);
    g.drawString(font, fit(font, message.getString(), WIDTH - 26), 14, 198, color, false);
  }

  @Override
  public void render(GuiGraphics g, int mx, int my, float delta) {
    super.render(g, mx, my, delta);
    if (mx < leftPos + 8 || mx >= leftPos + WIDTH - 8) return;
    int y = my - topPos;
    if (y >= 24 && y < 36 && font.width(current().header()) > WIDTH - 16)
      drawTooltip(g, mx, my, List.of(Component.literal(current().header())));
    if (y >= 194 && y < 210 && !offline && font.width(status) > WIDTH - 26)
      drawTooltip(g, mx, my, List.of(status));
  }

  @Override
  public boolean mouseScrolled(double x, double y, double dx, double dy) {
    if (answer.isMouseOver(x, y)) return answer.mouseScrolled(x, y, dx, dy);
    Point mouse = new Point((int) (x - leftPos), (int) (y - topPos));
    if (mouse.getX() < 8 || mouse.getX() >= WIDTH - 8 || mouse.getY() < 25 || mouse.getY() >= 151)
      return false;
    var scroll = mouse.getY() < 90 || current().options().isEmpty() ? bodyScroll : optionScroll;
    return scroll.isVisible() && scroll.onMouseWheel(mouse, dy);
  }

  @Override
  public void onClose() {
    Protocol.ClientReceiver.receiver = ignored -> {};
    switchToScreen(parent);
  }

  @Override
  public void removed() {
    Protocol.ClientReceiver.receiver = ignored -> {};
    super.removed();
  }
}
