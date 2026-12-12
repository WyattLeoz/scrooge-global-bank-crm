package com.scrooge.crm.meetingcopilot.domain.context;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * Which gathered rows are still current. Re-fetching a source (a Gmail message whose snippet became a full body)
 * produces a second row for the same kind + ref, because {@link ContextSelectionPolicy} removes duplicates by
 * content, not by identity. Of the rows sharing a kind + ref, only the newest (highest ordinal) is <em>live</em>;
 * the older ones are <em>superseded</em>: kept, so an earlier answer can still preview exactly what it cited, but
 * never counted against the budget and never offered to the model again.
 *
 * <p>Pure - no Spring, no I/O, no clock - and derived from the rows alone, so it needs no schema change and
 * reads correctly on a snapshot that was duplicated before this rule existed.
 */
public final class SupersessionPolicy {

    private record Key(SourceKind kind, String ref) {
        static Key of(ContextItem item) {
            return new Key(item.sourceKind(), item.sourceRef());
        }

        static Key of(ContextCandidate candidate) {
            return new Key(candidate.sourceKind(), candidate.sourceRef());
        }
    }

    /** The ids of every row that a newer row for the same kind + ref has replaced. */
    public Set<UUID> supersededIds(List<ContextItem> items) {
        Objects.requireNonNull(items, "items");
        Map<Key, ContextItem> newest = new HashMap<>();
        for (ContextItem item : items) {
            newest.merge(Key.of(item), item, (a, b) -> b.ordinal() > a.ordinal() ? b : a);
        }
        Set<UUID> superseded = new HashSet<>();
        for (ContextItem item : items) {
            if (newest.get(Key.of(item)) != item) {
                superseded.add(item.id());
            }
        }
        return superseded;
    }

    /** The rows still in force, in the order given. */
    public List<ContextItem> live(List<ContextItem> items) {
        Set<UUID> superseded = supersededIds(items);
        return items.stream().filter(item -> !superseded.contains(item.id())).toList();
    }

    /**
     * What the selection policy should choose from after a fetch: the live rows the fetch does not refresh, then
     * the fetched candidates. A live row that a fetched candidate has the same kind + ref as is left out so the
     * candidate stands in for it; its old content must not take up budget beside its replacement.
     */
    public List<ContextCandidate> pool(List<ContextItem> existing, List<ContextCandidate> fetched) {
        Objects.requireNonNull(fetched, "fetched");
        Set<Key> refreshed = new HashSet<>();
        fetched.forEach(candidate -> refreshed.add(Key.of(candidate)));
        List<ContextCandidate> pool = new ArrayList<>();
        for (ContextItem item : live(existing)) {
            if (!refreshed.contains(Key.of(item))) {
                pool.add(item.toCandidate());
            }
        }
        pool.addAll(fetched);
        return pool;
    }
}
