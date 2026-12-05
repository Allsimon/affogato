package org.affogato.lsp;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * The nixpkgs the files of a locked flake or devenv project take: the one its {@code flake.lock} or
 * {@code devenv.lock}, of the same format, pins.
 */
final class FlakeLock {
    private static final String NIXPKGS = "nixpkgs";

    private record Read(long modified, long length, String nixpkgs) {}

    private static final Map<String, Read> read = new HashMap<>();

    private FlakeLock() {}

    /**
     * The lock of the file at {@code path}: the {@code flake.lock} beside the nearest {@code flake.nix} above it, or
     * the {@code devenv.lock} of a nearer folder; null when that flake has no lock or there is none.
     */
    static File lock(String path) {
        if (path == null) return null;
        for (File dir = new File(path).getParentFile(); dir != null; dir = dir.getParentFile()) {
            if (new File(dir, "flake.nix").isFile()) {
                File lock = new File(dir, "flake.lock");
                return lock.isFile() ? lock : null;
            }
            File devenv = new File(dir, "devenv.lock");
            if (devenv.isFile()) return devenv;
        }
        return null;
    }

    /**
     * The expression of the nixpkgs {@code lock} pins: its input named {@code nixpkgs}, else its first from a nixpkgs
     * repository; null when it has none or is unreadable.
     */
    static String nixpkgs(File lock) {
        synchronized (read) {
            Read cached = read.get(lock.getPath());
            if (cached != null && cached.modified() == lock.lastModified() && cached.length() == lock.length())
                return cached.nixpkgs();
            String nixpkgs = expression(lock);
            read.put(lock.getPath(), new Read(lock.lastModified(), lock.length(), nixpkgs));
            return nixpkgs;
        }
    }

    private static String expression(File lock) {
        Map<?, ?> nodes;
        Object rootName;
        try (InputStream in = new FileInputStream(lock)) {
            if (!(Json.parse(new String(in.readAllBytes(), StandardCharsets.UTF_8)) instanceof Map<?, ?> json)
                    || !(json.get("nodes") instanceof Map<?, ?> n)) return null;
            nodes = n;
            rootName = json.get("root") instanceof String r ? r : "root";
        } catch (IOException | RuntimeException e) {
            return null;
        }
        if (!(nodes.get(rootName) instanceof Map<?, ?> root) || !(root.get("inputs") instanceof Map<?, ?> inputs))
            return null;
        List<Object> names = new ArrayList<>(inputs.keySet());
        if (names.remove(NIXPKGS)) names.addFirst(NIXPKGS);
        for (Object name : names) {
            String node = resolve(nodes, rootName, inputs.get(name), 0);
            if (node == null || !(nodes.get(node) instanceof Map<?, ?> n) || !(n.get("locked") instanceof Map<?, ?> l))
                continue;
            if (name.equals(NIXPKGS) || fromNixpkgs(l))
                return "import (builtins.fetchTree (builtins.fromJSON (builtins.readFile " + string(lock.getPath())
                        + ")).nodes." + string(node) + ".locked) { }";
        }
        return null;
    }

    /** The node an input stands for: a node name, or a {@code follows} path from the root. */
    private static String resolve(Map<?, ?> nodes, Object rootName, Object input, int depth) {
        if (input instanceof String node) return node;
        if (!(input instanceof List<?> path) || depth > nodes.size()) return null;
        Object node = rootName;
        for (Object name : path) {
            if (!(nodes.get(node) instanceof Map<?, ?> n) || !(n.get("inputs") instanceof Map<?, ?> inputs))
                return null;
            node = resolve(nodes, rootName, inputs.get(name), depth + 1);
            if (node == null) return null;
        }
        return (String) node;
    }

    private static boolean fromNixpkgs(Map<?, ?> locked) {
        return NIXPKGS.equals(locked.get("repo")) || locked.get("url") instanceof String url && url.contains(NIXPKGS);
    }

    private static String string(String s) {
        return "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"").replace("${", "\\${") + "\"";
    }
}
