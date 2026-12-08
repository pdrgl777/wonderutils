package br.wonder.utils;

import io.github.silentdevelopment.headdb.HeadDBService;
import io.github.silentdevelopment.headdb.database.DatabaseStatus;
import io.github.silentdevelopment.headdb.model.HeadCategory;
import io.github.silentdevelopment.headdb.model.HeadId;
import io.github.silentdevelopment.headdb.query.HeadQuery;
import io.github.silentdevelopment.headdb.query.HeadQueryResult;
import io.github.silentdevelopment.headdb.query.HeadSort;
import io.github.silentdevelopment.headdb.query.SortDirection;
import io.github.silentdevelopment.headdb.registry.HeadRegistry;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import org.bukkit.Bukkit;
import org.bukkit.plugin.RegisteredServiceProvider;

/** The head library backed by the HeadDB plugin (github.com/SilentDevelopment/HeadDB). */
final class HeadDbLibrary implements HeadLibrary {

    private final HeadDBService service;

    private HeadDbLibrary(HeadDBService service) {
        this.service = service;
    }

    /** Null when HeadDB hasn't published its service (not installed, or still starting). */
    static HeadLibrary create() {
        RegisteredServiceProvider<HeadDBService> reg = Bukkit.getServicesManager().getRegistration(HeadDBService.class);
        return reg == null ? null : new HeadDbLibrary(reg.getProvider());
    }

    private HeadRegistry registry() {
        return service.registry();
    }

    @Override
    public String problem() {
        DatabaseStatus status = service.status();
        if (status.available()) return null;
        return switch (status.state()) {
            case LOADING, NOT_LOADED -> "A biblioteca ainda está carregando. Tenta de novo daqui a pouco.";
            default -> "O HeadDB não conseguiu carregar as cabeças. Avisa um admin.";
        };
    }

    @Override
    public Object version() {
        DatabaseStatus status = service.status();
        return status.loadedAt() + "|" + status.manifestId();
    }

    @Override
    public List<Category> categories() {
        List<Category> out = new ArrayList<>();
        for (HeadCategory c : registry().categories()) out.add(new Category(c.id(), c.name()));
        out.sort(Comparator.comparing(c -> c.name().toLowerCase(java.util.Locale.ROOT)));
        return out;
    }

    @Override
    public Page category(String categoryId, int offset, int limit) {
        HeadQueryResult r = registry().search(HeadQuery.builder()
            .category(categoryId).sort(HeadSort.NAME).direction(SortDirection.ASCENDING)
            .offset(offset).limit(Math.min(limit, HeadQuery.MAX_LIMIT)).build());
        return new Page(convert(r.heads()), r.total());
    }

    @Override
    public List<Head> search(String text, int limit) {
        if (text.isBlank()) return List.of();
        HeadQueryResult r = registry().search(HeadQuery.builder()
            .text(text).sort(HeadSort.RELEVANCE).direction(SortDirection.DESCENDING)
            .limit(Math.min(limit, HeadQuery.MAX_LIMIT)).build());
        return convert(r.heads());
    }

    @Override
    public Head find(String id) {
        try {
            return registry().find(new HeadId(id)).map(HeadDbLibrary::convert).orElse(null);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private static List<Head> convert(List<io.github.silentdevelopment.headdb.model.Head> heads) {
        List<Head> out = new ArrayList<>(heads.size());
        for (var h : heads) out.add(convert(h));
        return out;
    }

    private static Head convert(io.github.silentdevelopment.headdb.model.Head h) {
        return new Head(h.id().value(), h.name(), h.texture().hash());
    }
}
