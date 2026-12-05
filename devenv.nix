{
  pkgs,
  config,
  ...
}:
{

  languages.java = {
    enable = true;
    jdk.package = pkgs.jdk25;
    lsp.enable = false;
  };

  outputs.affogato = pkgs.callPackage ./nix/package.nix { nix = pkgs.nixVersions.nix_2_35; };

  treefmt = {
    enable = true;
    config = {
      settings.formatter.affogato = {
        command = "${config.outputs.affogato}/bin/affogato";
        options = [
          "fix"
          "--quiet"
        ];
        includes = [ "*.nix" ];
      };
      # Test fixtures, Nix's corepkgs and example packages are kept byte for byte.
      settings.global.excludes = [
        "*/src/test/**"
        "language/src/main/**"
        "web/playground/kcgi.nix"
      ];
    };
  };

  git-hooks.hooks.treefmt.enable = true;

  # Fails when devenv and the flake drift apart: different nixpkgs locks or a different affogato derivation.
  enterTest =
    let
      rev = file: (builtins.fromJSON (builtins.readFile file)).nodes.nixpkgs.locked.rev;
    in
    ''
      if [ ${rev ./flake.lock} != ${rev ./devenv.lock} ]; then
        echo "flake.lock locks nixpkgs ${rev ./flake.lock}, devenv.lock locks ${rev ./devenv.lock}" >&2
        exit 1
      fi
      flake=$(nix eval --raw .#affogato.drvPath)
      devenv=${builtins.unsafeDiscardStringContext config.outputs.affogato.drvPath}
      if [ "$flake" != "$devenv" ]; then
        echo "flake builds $flake, devenv builds $devenv" >&2
        exit 1
      fi
    '';

}
