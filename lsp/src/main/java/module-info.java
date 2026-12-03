/**
 * A language server for Nix over stdio: the linter's diagnostics, the formatter, and navigation over the parser's
 * tree.
 *
 * @jenesis.release 21
 * @jenesis.bom pin-affogato.properties
 * @jenesis.bom palantir:tool/pin-affogato.properties
 * @jenesis.pin palantir/module/build.jenesis 0.18.2 SHA-256/18494e5406c1a6da0718318cc4037b98ba2c28ce1b1b250580e1b33afd6db7a9
 * @jenesis.pin palantir/module/build.jenesis.plugin.palantir 0.2.0 SHA-256/f898acd9e03d753cdcdc7e41e0eeb9f21915496e99eb0317aaf443c8df49b73e
 */
module org.affogato.lsp {
    requires org.affogato.format;
    requires transitive org.affogato.lint;
    requires transitive org.affogato.parser;

    exports org.affogato.lsp;
}
