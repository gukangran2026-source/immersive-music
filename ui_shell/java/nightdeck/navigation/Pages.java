// SPDX-License-Identifier: GPL-3.0-or-later
package nightdeck.navigation;

import java.util.ArrayDeque;
import java.util.LinkedHashMap;
import java.util.Map;

/** One registry per host. A renderer receives a fresh scope on each build. */
public final class Pages<S> {
    public interface Renderer<S> { void render(S scope); }
    public enum Style { STANDARD, EXPAND }
    public static final class Page<S> {
        public final String id, title, close, icon;
        public final Style style;
        public final boolean settingsChild;
        public final Renderer<S> content;
        public Page(String id, String title, String close, String icon, Style style,
                    boolean settingsChild, Renderer<S> content) {
            if (id == null || id.isEmpty() || title == null || close == null || icon == null
                    || style == null || content == null) throw new IllegalArgumentException("Incomplete page");
            this.id = id; this.title = title; this.close = close; this.icon = icon;
            this.style = style; this.settingsChild = settingsChild; this.content = content;
        }
    }
    private final Map<String, Page<S>> routes = new LinkedHashMap<>();
    private final ArrayDeque<String> stack = new ArrayDeque<>();
    public void register(Page<S> page) {
        if (routes.containsKey(page.id)) throw new IllegalArgumentException("Duplicate page: " + page.id);
        routes.put(page.id, page);
    }
    public Page<S> get(String id) {
        Page<S> page = routes.get(id);
        if (page == null) throw new IllegalArgumentException("Unknown page: " + id);
        return page;
    }
    public Iterable<Page<S>> entries() { return java.util.Collections.unmodifiableCollection(routes.values()); }
    public String current() { return stack.peek(); }
    public boolean open(String id) {
        get(id);
        if (id.equals(current())) return false;
        stack.push(id);
        return true;
    }
    public boolean back() { return stack.poll() != null; }
    public void clear() { stack.clear(); }
}
