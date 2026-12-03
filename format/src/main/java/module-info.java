/**
 * A formatter for the Nix language, in the style of nixfmt (RFC 166).
 *
 * <p>It ports nixfmt 1.5.0 (https://github.com/NixOS/nixfmt, MPL-2.0) on top of affogato's parser.
 *
 * @jenesis.release 21
 * @jenesis.bom pin-affogato.properties
 * @jenesis.bom palantir:tool/pin-affogato.properties
 * @jenesis.pin palantir/module/build.jenesis 0.18.2 SHA-256/18494e5406c1a6da0718318cc4037b98ba2c28ce1b1b250580e1b33afd6db7a9
 * @jenesis.pin palantir/module/build.jenesis.plugin.palantir 0.2.0 SHA-256/f898acd9e03d753cdcdc7e41e0eeb9f21915496e99eb0317aaf443c8df49b73e
 */
module org.affogato.format {
    requires org.affogato.parser;

    exports org.affogato.format;
}
