{
  description = "affogato: a Nix language implementation on Java";

  inputs.nixpkgs.url = "github:NixOS/nixpkgs/nixos-unstable";

  outputs =
    { nixpkgs, ... }:
    let
      inherit (nixpkgs) lib;
      systems = [
        "x86_64-linux"
        "aarch64-linux"
      ];
      perSystem =
        pkgs:
        let
          # The Nix whose language tests vendir.yml vendors, and whose builtins tools/generator documents; the vendir-nix
          # check keeps vendir in step.
          nix = pkgs.nixVersions.nix_2_35;
          affogato = pkgs.callPackage ./nix/package.nix { inherit nix; };
          packages = {
            inherit affogato;
            affogato-native = affogato.native;
            inherit (affogato) docs playground site;
            maven-repo = affogato.mavenRepo;
            default = affogato;
          };
        in
        {
          inherit packages;

          checks =
            packages
            // {
              inherit (affogato) tests generated;
              playground-tests = affogato.playgroundTests;
            }
            // import ./nix/checks {
              inherit
                pkgs
                affogato
                nix
                nixpkgs
                ;
            };

          # Not callPackage: it would add override functions next to the shells.
          devShells = import ./nix/editors { inherit pkgs affogato nixpkgs; } // {
            default = pkgs.mkShell {
              packages = [
                pkgs.jdk25_headless
                nix
                pkgs.vendir
              ];
              JAVA_HOME = pkgs.jdk25_headless;
              # Jenesis looks for native-image there before the running JDK.
              GRAALVM_HOME = pkgs.graalvmPackages.graalvm-ce-musl;
            };
          };
        };
      bySystem = lib.genAttrs systems (system: perSystem nixpkgs.legacyPackages.${system});
    in
    lib.genAttrs [ "packages" "checks" "devShells" ] (
      output: lib.mapAttrs (_: outputs: outputs.${output}) bySystem
    );
}
