package br.wonder.utils;

import java.util.List;

/**
 * Where the head library gets its heads from. The only implementation talks to the HeadDB plugin,
 * but nothing outside {@link HeadDbLibrary} touches HeadDB's classes: if HeadDB is missing (or its
 * classes can't be reached) the rest of the plugin still loads and the library just says so.
 */
interface HeadLibrary {

    /** One head: its id in the database, its name and the texture hash on textures.minecraft.net. */
    record Head(String id, String name, String texture) {}

    record Category(String id, String name) {}

    record Page(List<Head> heads, int total) {}

    /** Null when ready; otherwise a short message saying why it can't be used right now. */
    String problem();

    /** Changes when the database is reloaded, so cached pages can be thrown away. */
    Object version();

    List<Category> categories();

    Page category(String categoryId, int offset, int limit);

    List<Head> search(String text, int limit);

    Head find(String id);
}
