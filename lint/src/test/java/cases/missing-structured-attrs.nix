{
  stdenv,
  buildGoModule,
  buildPythonPackage,
  buildHomeAssistantComponent,
  pname,
  version,
}:
{
  plain = stdenv.mkDerivation {
    pname = "plain";
    version = "1.0";

    strictDeps = true;
  };

  final = stdenv.mkDerivation (finalAttrs: {
    inherit pname version;
    meta.description = "${finalAttrs.pname} example";
  });

  go = buildGoModule {
    # The comment stays with `src`.
    src = ./.;
    vendorHash = null;
  };

  set = stdenv.mkDerivation {
    pname = "set";
    __structuredAttrs = true;
  };

  # Deliberately off.
  off = stdenv.mkDerivation {
    pname = "off";
    __structuredAttrs = false;
  };

  # Defaults to `true`.
  python = buildPythonPackage {
    inherit pname version;
  };

  # So does Home Assistant's builder.
  component = buildHomeAssistantComponent {
    inherit pname version;
  };

  # After the comment that ends the line of `version`.
  commented = stdenv.mkDerivation {
    pname = "commented";
    version = "1.0"; # pinned

    src = ./.;
  };

  # Above the comment of the first binding.
  braced = stdenv.mkDerivation { # no name
    # The sources.
    src = ./.;
  };

  inline = stdenv.mkDerivation { pname = "inline"; };
  empty = stdenv.mkDerivation { };
}
