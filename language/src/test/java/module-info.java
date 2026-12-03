/**
 * Runs NixOS/nix's language test suite against affogato.
 *
 * @jenesis.release 25
 * @jenesis.bom pin-affogato.properties
 * @jenesis.bom jacoco:agent/pin-affogato.properties
 * @jenesis.bom jacoco:tool/pin-affogato.properties
 * @jenesis.bom palantir:tool/pin-affogato.properties
 * @jenesis.test org.affogato
 * @jenesis.pin jacoco/module/build.jenesis 0.18.2 SHA-256/18494e5406c1a6da0718318cc4037b98ba2c28ce1b1b250580e1b33afd6db7a9
 * @jenesis.pin jacoco/module/build.jenesis.plugin.jacoco 0.2.1 SHA-256/59f21959abeff99df6223a56f31715671d53f1fff0b6f3500f4c93cd1a53b47d
 * @jenesis.pin palantir/module/build.jenesis 0.18.2 SHA-256/18494e5406c1a6da0718318cc4037b98ba2c28ce1b1b250580e1b33afd6db7a9
 * @jenesis.pin palantir/module/build.jenesis.plugin.palantir 0.2.0 SHA-256/f898acd9e03d753cdcdc7e41e0eeb9f21915496e99eb0317aaf443c8df49b73e
 */
module org.affogato.test {
    requires org.affogato;
    requires org.affogato.parser;
    requires org.affogato.lint;
    requires org.junit.jupiter;
    requires org.assertj.core;
}
