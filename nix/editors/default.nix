{
  pkgs,
  affogato,
  nixpkgs,
}:
let
  editor =
    file:
    pkgs.mkShell {
      packages = [
        affogato
        (pkgs.callPackage file {
          inherit affogato;
          settings.nixpkgs.expr = "import ${nixpkgs} { }";
        })
      ];
    };
in
{
  vscodium = editor ./vscodium.nix;
  zed = editor ./zed.nix;
}
