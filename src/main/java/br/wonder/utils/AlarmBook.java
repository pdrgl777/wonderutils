package br.wonder.utils;

import java.text.Normalizer;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import org.bukkit.Material;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.BookMeta;

/**
 * The log book of an alarm: a cover page, then the visits from newest to oldest. Lines are broken
 * by hand, measured in pixels of the default font (a page is 114 px wide and 14 lines tall), and a
 * visit never goes across two pages. No clickable text, so it reads the same on Bedrock.
 */
final class AlarmBook {

    private static final int WIDTH = 113;
    private static final int LINES = 14;
    private static final int MAX_ACTION_LINES = 5;
    private static final String SEP = "§7" + "-".repeat(18);
    private static final DateTimeFormatter HOUR = DateTimeFormatter.ofPattern("HH:mm");
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("dd/MM");
    private static final DateTimeFormatter FULL = DateTimeFormatter.ofPattern("dd/MM/yyyy");

    private AlarmBook() {}

    static ItemStack build(AlarmStore.Alarm a, ZoneId zone) {
        ItemStack book = new ItemStack(Material.WRITTEN_BOOK);
        BookMeta meta = (BookMeta) book.getItemMeta();
        meta.setTitle("Registro");
        meta.setAuthor("Wonder Utils");
        List<Component> pages = new ArrayList<>();
        for (String page : pages(a, zone)) pages.add(LegacyComponentSerializer.legacySection().deserialize(page));
        meta.addPages(pages.toArray(Component[]::new));
        book.setItemMeta(meta);
        return book;
    }

    static List<String> pages(AlarmStore.Alarm a, ZoneId zone) {
        List<String> pages = new ArrayList<>();
        pages.add(cover(a, zone));
        if (a.visits.isEmpty()) {
            pages.add("§0Nenhuma visita ainda.");
            return pages;
        }
        List<String> page = new ArrayList<>();
        for (AlarmStore.Visit v : a.visits) {
            List<String> block = visit(v, zone);
            int need = block.size() + (page.isEmpty() ? 0 : 1);
            if (page.size() + need > LINES) {
                pages.add(String.join("\n", page));
                page.clear();
            }
            if (!page.isEmpty()) page.add(SEP);
            page.addAll(block);
        }
        if (!page.isEmpty()) pages.add(String.join("\n", page));
        return pages;
    }

    private static String cover(AlarmStore.Alarm a, ZoneId zone) {
        List<String> lines = new ArrayList<>();
        lines.add(center("ALARME", true, "§0§l"));
        for (String l : wrap(a.name, WIDTH, false)) lines.add(center(l, false, "§0"));
        lines.add(SEP);
        lines.add("§0Visitas: " + a.visits.size());
        if (!a.visits.isEmpty()) {
            AlarmStore.Visit last = a.visits.get(0);
            lines.add("§0Última: " + day(last.end, zone, true) + " " + time(last.end, zone));
            String top = mostSeen(a);
            if (top != null) lines.addAll(wrapWithColor("Mais visto: " + top, "§0"));
        }
        lines.add(SEP);
        lines.addAll(wrapWithColor("Dono: " + a.ownerName, "§0"));
        lines.add("§8Desde " + FULL.format(at(a.created, zone)));
        return String.join("\n", lines);
    }

    private static List<String> visit(AlarmStore.Visit v, ZoneId zone) {
        List<String> lines = new ArrayList<>();
        String when = day(v.start, zone, false) + " · " + time(v.start, zone);
        if (!time(v.start, zone).equals(time(v.end, zone))) when += "-" + time(v.end, zone);
        lines.add("§8" + when);
        String name = cutToWidth(v.name, v.trusted ? WIDTH - 12 : WIDTH, !v.trusted);
        lines.add(v.trusted ? "§2✔ " + name : "§4§l" + name);

        List<String> acts = new ArrayList<>();
        for (Map.Entry<String, Integer> e : v.actions.entrySet()) {
            acts.add(e.getValue() > 1 ? e.getKey() + " " + e.getValue() + "x" : e.getKey());
        }
        // drop actions from the end until it fits, then say how many were left out
        for (int keep = acts.size(); keep >= 1; keep--) {
            String text = String.join(", ", acts.subList(0, keep));
            if (keep < acts.size()) text += " e mais " + (acts.size() - keep);
            List<String> wrapped = wrap(text, WIDTH - 4, false);
            if (wrapped.size() <= MAX_ACTION_LINES || keep == 1) {
                for (int i = 0; i < wrapped.size() && i < MAX_ACTION_LINES; i++) lines.add("§0 " + wrapped.get(i));
                break;
            }
        }
        return lines;
    }

    private static String mostSeen(AlarmStore.Alarm a) {
        Map<UUID, Integer> count = new HashMap<>();
        Map<UUID, String> names = new HashMap<>();
        for (AlarmStore.Visit v : a.visits) {
            count.merge(v.player, 1, Integer::sum);
            names.putIfAbsent(v.player, v.name);
        }
        UUID best = null;
        for (Map.Entry<UUID, Integer> e : count.entrySet()) {
            if (best == null || e.getValue() > count.get(best)) best = e.getKey();
        }
        return best == null ? null : names.get(best);
    }

    // ------------------------------------------------------------------ dates

    private static ZonedDateTime at(long millis, ZoneId zone) {
        return Instant.ofEpochMilli(millis).atZone(zone);
    }

    static String time(long millis, ZoneId zone) {
        return HOUR.format(at(millis, zone));
    }

    /** "Hoje", "Ontem" or dd/MM. */
    static String day(long millis, ZoneId zone, boolean lower) {
        LocalDate d = at(millis, zone).toLocalDate();
        LocalDate today = LocalDate.now(zone);
        if (d.equals(today)) return lower ? "hoje" : "Hoje";
        if (d.equals(today.minusDays(1))) return lower ? "ontem" : "Ontem";
        return DAY.format(d);
    }

    // ------------------------------------------------------------------ measuring text

    private static List<String> wrapWithColor(String text, String color) {
        List<String> out = new ArrayList<>();
        for (String l : wrap(text, WIDTH, false)) out.add(color + l);
        return out;
    }

    private static String center(String text, boolean bold, String format) {
        int pad = Math.max(0, (WIDTH - width(text, bold)) / 2 / 4);
        return " ".repeat(pad) + format + text;
    }

    /** Breaks at spaces; a word longer than a line is cut. */
    static List<String> wrap(String text, int max, boolean bold) {
        List<String> lines = new ArrayList<>();
        StringBuilder line = new StringBuilder();
        for (String word : text.split(" ")) {
            if (word.isEmpty()) continue;
            String tryLine = line.isEmpty() ? word : line + " " + word;
            if (width(tryLine, bold) <= max) {
                line.setLength(0);
                line.append(tryLine);
                continue;
            }
            if (!line.isEmpty()) lines.add(line.toString());
            line.setLength(0);
            line.append(cutToWidth(word, max, bold));
        }
        if (!line.isEmpty()) lines.add(line.toString());
        return lines;
    }

    private static String cutToWidth(String s, int max, boolean bold) {
        if (width(s, bold) <= max) return s;
        StringBuilder out = new StringBuilder();
        for (char c : s.toCharArray()) {
            if (width(out + String.valueOf(c) + ".", bold) > max) break;
            out.append(c);
        }
        return out + ".";
    }

    static int width(String s, boolean bold) {
        int w = 0;
        for (char c : s.toCharArray()) w += charWidth(c) + (bold ? 1 : 0);
        return w;
    }

    /** Advance of each character in the default font, the 1 px gap included. */
    private static int charWidth(char c) {
        char base = c < 128 ? c : Normalizer.normalize(String.valueOf(c), Normalizer.Form.NFD).charAt(0);
        return switch (base) {
            case '!', ',', '.', ':', ';', 'i', '|', '\'', '·' -> 2;
            case '`', 'l' -> 3;
            case 'I', '[', ']', 't', ' ' -> 4;
            case '"', '(', ')', '*', '<', '>', 'f', 'k', '{', '}' -> 5;
            case '@', '~' -> 7;
            default -> base < 128 ? 6 : 9;
        };
    }
}
