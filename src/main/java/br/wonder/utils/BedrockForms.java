package br.wonder.utils;

import java.util.UUID;
import java.util.function.Consumer;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.geysermc.cumulus.form.CustomForm;
import org.geysermc.floodgate.api.FloodgateApi;

/**
 * Text input for Bedrock players through a Floodgate form. On Bedrock the chat stays open after
 * sending a message, and a chest menu can't open over it, so asking in chat and reopening the menu
 * never shows anything. Every Floodgate class stays in here; without Floodgate this does nothing.
 */
final class BedrockForms {

    private BedrockForms() {}

    static boolean isBedrock(Player p) {
        if (!Bukkit.getPluginManager().isPluginEnabled("floodgate")) return false;
        try {
            return FloodgateApi.getInstance().isFloodgatePlayer(p.getUniqueId());
        } catch (LinkageError | RuntimeException e) {
            return false;
        }
    }

    /**
     * Opens a form with one text field. {@code done} runs on the main thread with what was typed,
     * or null if the form was closed. Returns false if the form couldn't be sent.
     */
    static boolean askText(Plugin plugin, Player p, String title, String label, String placeholder, Consumer<String> done) {
        if (!isBedrock(p)) return false;
        try {
            UUID id = p.getUniqueId();
            CustomForm form = CustomForm.builder()
                .title(title)
                .input(label, placeholder)
                .validResultHandler(r -> {
                    String text = r.asInput(0);
                    Bukkit.getScheduler().runTask(plugin, () -> done.accept(text == null ? "" : text));
                })
                .closedOrInvalidResultHandler(() -> Bukkit.getScheduler().runTask(plugin, () -> done.accept(null)))
                .build();
            return FloodgateApi.getInstance().sendForm(id, form);
        } catch (LinkageError | RuntimeException e) {
            plugin.getLogger().warning("Não deu pra abrir o formulário do Bedrock: " + e);
            return false;
        }
    }
}
