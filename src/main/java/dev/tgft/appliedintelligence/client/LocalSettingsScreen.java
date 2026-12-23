package dev.tgft.appliedintelligence.client;

import static dev.tgft.appliedintelligence.client.TerminalExtension.*;
import static dev.tgft.appliedintelligence.client.TerminalUi.*;

import appeng.client.gui.Icon;
import appeng.client.gui.style.BackgroundGenerator;
import appeng.client.gui.widgets.AE2Button;
import appeng.client.gui.widgets.IconButton;
import com.google.gson.*;
import dev.tgft.appliedintelligence.Protocol;
import dev.tgft.appliedintelligence.local.AgentBackend;
import java.util.EnumMap;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import org.lwjgl.util.tinyfd.TinyFileDialogs;

/** Settings belong to the local private world owner, not an arbitrary game server. */
final class LocalSettingsScreen extends Screen {
  private AgentBackend provider = AgentBackend.CODEX;
  private final EnumMap<AgentBackend, String> executableByProvider =
      new EnumMap<>(AgentBackend.class);
  private final EnumMap<AgentBackend, AE2Button> providers = new EnumMap<>(AgentBackend.class);
  private AE2Button save, recheck;
  private IconButton browseExecutable, browseWorkspace;
  private static final int WIDTH = 264, HEIGHT = 236;
  private final Screen parent;
  private EditBox executable, workspace, context;
  private String executableDraft = "", workspaceDraft = "", version = "", contextDraft = "0";
  private String status = "local_loading";
  private boolean loaded, dirty, pendingSave;
  private long nextPoll, pollSent;
  private boolean polling;

  LocalSettingsScreen(Screen parent) {
    super(label("local_settings"));
    this.parent = parent;
  }

  private int left() {
    return (width - WIDTH) / 2;
  }

  private int top() {
    return Math.max(0, (height - HEIGHT) / 2);
  }

  static String safeDialogDefault(String value) {
    if (value == null || value.isBlank() || value.length() > 1024) return "";
    if (value
        .chars()
        .anyMatch(
            c ->
                Character.isISOControl(c)
                    || c == '\''
                    || c == '"'
                    || c == '`'
                    || c == '$'
                    || c == ';'
                    || c == '|'
                    || c == '&'
                    || c == '<'
                    || c == '>')) return "";
    return value;
  }

  private IconButton button(Icon icon, String key, int x, int y, Runnable action) {
    var button = iconButton(icon, key, action);
    button.setPosition(left() + x, top() + y);
    return addRenderableWidget(button);
  }

  @Override
  protected void init() {
    Protocol.ClientReceiver.receiver = this::receive;
    int x = left() + 8;
    for (var agent : AgentBackend.values()) {
      int size =
          switch (agent) {
            case CODEX -> 46;
            case DEEPSEEK -> 98;
            case PI -> 27;
            case OPENCODE -> 68;
          };
      var tab =
          new AE2Button(
              x, top() + 24, size, 18, Component.literal(agent.label), b -> choose(agent));
      providers.put(agent, addRenderableWidget(tab));
      x += size + 3;
    }
    executable = new NativeTextField(font, left() + 10, top() + 65, 218, label("local_executable"));
    executable.setMaxLength(2048);
    executable.setValue(executableDraft);
    executable.setResponder(
        value -> {
          executableDraft = value;
          markDirty();
        });
    addRenderableWidget(executable);
    workspace = new NativeTextField(font, left() + 10, top() + 97, 218, label("local_workspace"));
    workspace.setMaxLength(2048);
    workspace.setValue(workspaceDraft);
    workspace.setResponder(
        value -> {
          workspaceDraft = value;
          markDirty();
        });
    addRenderableWidget(workspace);
    context = new NativeTextField(font, left() + 195, top() + 119, 57, label("context_setting"));
    context.setMaxLength(7);
    context.setValue(contextDraft);
    context.setFilter(v -> v.matches("[0-9]*"));
    context.setResponder(
        v -> {
          contextDraft = v;
          markDirty();
        });
    addRenderableWidget(context);
    button(Icon.BACK, "local_back", -18, 4, this::onClose);
    save =
        addRenderableWidget(
            new PrimaryButton(
                left() + 118,
                top() + 208,
                138,
                20,
                label("local_save_check"),
                b -> {
                  if (!loaded || pendingSave) return;
                  JsonObject data = new JsonObject();
                  data.addProperty("provider", provider.id);
                  data.addProperty("executable", executable.getValue());
                  data.addProperty("workspace", workspace.getValue());
                  int capacity;
                  try {
                    capacity =
                        Integer.parseInt(context.getValue().isEmpty() ? "0" : context.getValue());
                  } catch (NumberFormatException e) {
                    status = "context_invalid";
                    return;
                  }
                  if (capacity > 2_000_000) {
                    status = "context_invalid";
                    return;
                  }
                  data.addProperty("context_tokens", capacity);
                  pendingSave = true;
                  status = "local_checking";
                  updateControls();
                  Protocol.send("local_configure", data);
                }));
    recheck =
        addRenderableWidget(
            new AE2Button(
                left() + 8,
                top() + 208,
                104,
                20,
                label("local_recheck"),
                b -> {
                  status = "local_checking";
                  updateControls();
                  Protocol.send("local_check", new JsonObject());
                }));
    browseExecutable =
        button(
            Icon.PATTERN_ACCESS_SHOW,
            "local_browse_executable",
            236,
            59,
            () -> {
              try {
                String path =
                    TinyFileDialogs.tinyfd_openFileDialog(
                        label("local_browse_executable").getString(),
                        safeDialogDefault(executable.getValue()),
                        (org.lwjgl.PointerBuffer) null,
                        null,
                        false);
                if (path != null) executable.setValue(path);
              } catch (RuntimeException | LinkageError e) {
                status = "local_dialog_error";
              }
            });
    browseWorkspace =
        button(
            Icon.PATTERN_ACCESS_SHOW,
            "local_browse_workspace",
            236,
            91,
            () -> {
              try {
                String path =
                    TinyFileDialogs.tinyfd_selectFolderDialog(
                        label("local_browse_workspace").getString(),
                        safeDialogDefault(workspace.getValue()));
                if (path != null) workspace.setValue(path);
              } catch (RuntimeException | LinkageError e) {
                status = "local_dialog_error";
              }
            });
    updateControls();
    polling = false;
    nextPoll = System.currentTimeMillis() + 250;
  }

  private void choose(AgentBackend agent) {
    if (agent == provider || !loaded || pendingSave) return;
    executableByProvider.put(provider, executable.getValue());
    provider = agent;
    executable.setValue(executableByProvider.getOrDefault(agent, agent.executable));
    markDirty();
  }

  private void markDirty() {
    if (!loaded) return;
    dirty = true;
    status = "local_unsaved";
    updateControls();
  }

  private void updateControls() {
    boolean editable = loaded && !pendingSave;
    providers.values().forEach(tab -> tab.active = editable);
    executable.setEditable(editable);
    workspace.setEditable(editable);
    context.setEditable(editable);
    browseExecutable.active = browseWorkspace.active = editable;
    save.active = editable && !status.equals("local_checking");
    recheck.active = save.active && !dirty;
  }

  private void receive(String raw) {
    try {
      JsonObject response = JsonParser.parseString(raw).getAsJsonObject();
      polling = false;
      if (response.has("local_saved")) {
        dirty = false;
        pendingSave = false;
      }
      if (response.has("local")) {
        JsonObject local =
            response.has("local_config")
                ? response.getAsJsonObject("local_config")
                : response.getAsJsonObject("local");
        if (!loaded) {
          provider =
              AgentBackend.of(
                  local.has("provider") ? local.get("provider").getAsString() : "codex");
          executable.setValue(local.get("executable").getAsString());
          workspace.setValue(local.get("workspace").getAsString());
          context.setValue(
              local.has("context_tokens") ? local.get("context_tokens").getAsString() : "0");
          loaded = true;
        }
        if (!dirty && !pendingSave) {
          String key = local.get("status").getAsString();
          status = key.equals("local_not_configured") ? "local_enter_paths" : key;
        }
        version = local.get("version").getAsString();
      }
      if (response.has("error_key")) {
        if (pendingSave) {
          pendingSave = false;
          dirty = true;
        }
        status = response.get("error_key").getAsString();
      }
    } catch (RuntimeException e) {
      pendingSave = false;
      status = "invalid_server_response";
    }
    updateControls();
  }

  @Override
  public void tick() {
    if (minecraft.player == null
        || minecraft.player.containerMenu == minecraft.player.inventoryMenu) {
      onClose();
      return;
    }
    if (System.currentTimeMillis() >= nextPoll
        && (!polling || System.currentTimeMillis() - pollSent > 30000)) {
      nextPoll = System.currentTimeMillis() + 1000;
      polling = true;
      pollSent = System.currentTimeMillis();
      Protocol.send("local_settings", new JsonObject());
    }
  }

  @Override
  public void renderBackground(GuiGraphics g, int mx, int my, float delta) {
    renderTransparentBackground(g);
    BackgroundGenerator.draw(WIDTH, HEIGHT, g, left(), top());
  }

  @Override
  public void render(GuiGraphics g, int mx, int my, float delta) {
    super.render(g, mx, my, delta);
    int x = left(), y = top();
    header(g, font, x, y, WIDTH, title, loaded ? provider.label : "");
    if (loaded) {
      var selected = providers.get(provider);
      g.fill(selected.getX(), y + 42, selected.getX() + selected.getWidth(), y + 44, INFO);
    }
    g.drawString(font, label("local_executable"), x + 8, y + 51, INK, false);
    g.drawString(font, label("local_workspace"), x + 8, y + 83, INK, false);
    g.drawString(font, label("context_setting"), x + 8, y + 119, INK, false);

    int color =
        switch (status) {
          case "local_ready" -> READY;
          case "local_loading", "local_checking", "local_enter_paths" -> INFO;
          case "local_unsaved" -> WARNING;
          default -> ERROR;
        };
    strip(g, x + 8, y + 137, WIDTH - 16, 36, color);
    var message = label(status);
    var lines = font.split(message, WIDTH - 28);
    boolean showVersion = !dirty && !pendingSave && !version.isBlank();
    int textTop = showVersion ? 141 : 156 - Math.min(3, lines.size()) * 5;
    for (int i = 0; i < Math.min(3, lines.size()); i++)
      g.drawString(font, lines.get(i), x + 14, y + textTop + i * 10, color, false);
    if (showVersion && lines.size() < 3)
      g.drawString(font, fit(font, version, WIDTH - 28), x + 14, y + 161, MUTED, false);
    var hint = font.split(label("local_install_hint"), WIDTH - 16);
    for (int i = 0; i < Math.min(2, hint.size()); i++)
      g.drawString(font, hint.get(i), x + 8, y + 181 + i * 10, MUTED, false);
    if (mx >= x + 8
        && mx < x + WIDTH - 8
        && my >= y + 137
        && my < y + 173
        && (lines.size() > 3
            || showVersion && (lines.size() == 3 || font.width(version) > WIDTH - 28)))
      g.renderTooltip(
          font, message.copy().append(dirty || pendingSave ? "" : "\n" + version), mx, my);
  }

  @Override
  public boolean isPauseScreen() {
    return false;
  }

  @Override
  public void onClose() {
    Protocol.ClientReceiver.receiver = ignored -> {};
    minecraft.screen = null;
    if (minecraft.player != null
        && minecraft.player.containerMenu != minecraft.player.inventoryMenu)
      minecraft.setScreen(parent);
    else minecraft.setScreen(null);
  }
}
