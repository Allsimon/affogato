/**
 * Writes the files the repository derives from its code and test data, or checks that they are up to date.
 *
 * @jenesis.release 25
 * @jenesis.bom pin-affogato.properties
 * @jenesis.bom palantir:tool/pin-affogato.properties
 * @jenesis.main org.affogato.tools.generator.Generate
 * @jenesis.pin palantir/module/build.jenesis 0.18.2 SHA-256/18494e5406c1a6da0718318cc4037b98ba2c28ce1b1b250580e1b33afd6db7a9
 * @jenesis.pin palantir/module/build.jenesis.plugin.palantir 0.2.0 SHA-256/f898acd9e03d753cdcdc7e41e0eeb9f21915496e99eb0317aaf443c8df49b73e
 */
module org.affogato.tools.generator {
    requires info.picocli;
    requires info.picocli.codegen;
    requires org.affogato.cli;
    requires org.affogato.lint;
    requires org.affogato.lsp;
}
