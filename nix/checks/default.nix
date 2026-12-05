{
  pkgs,
  affogato,
  nix,
  nixpkgs,
}:
let
  inherit (pkgs) lib;
in
{
  lint-builders = pkgs.callPackage ../lint-builders.nix { };
  nixpkgs-formatted = pkgs.runCommand "nixpkgs-formatted" { } ''
    ${lib.getExe affogato.native} format --check ${nixpkgs}
    touch $out
  '';
  vendir-nix =
    let
      lock = builtins.readFile ../../vendir.lock.yml;
      tag = builtins.match ".*tags:\n      - ([^\n]+)\n    path: \\.\n  path: language/src/test/java/lang\n.*" lock;
      locked = if tag == null then "no tag" else builtins.head tag;
    in
    pkgs.runCommand "vendir-nix" { } ''
      if [ ${lib.escapeShellArg locked} != ${lib.escapeShellArg nix.version} ]; then
        echo "vendir.lock.yml locks NixOS/nix ${locked} for the language tests, the dev shell has Nix ${nix.version}" >&2
        exit 1
      fi
      touch $out
    '';
}
