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
    __structuredAttrs = true;
  };

  final = stdenv.mkDerivation (finalAttrs: {
    inherit pname version;

    __structuredAttrs = true;
    meta.description = "${finalAttrs.pname} example";
  });

  go = buildGoModule {
    __structuredAttrs = true;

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

    __structuredAttrs = true;

    src = ./.;
  };

  # Above the comment of the first binding.
  braced = stdenv.mkDerivation { # no name
    __structuredAttrs = true;

    # The sources.
    src = ./.;
  };

  inline = stdenv.mkDerivation { pname = "inline"; __structuredAttrs = true; };
  empty = stdenv.mkDerivation { __structuredAttrs = true; };
}
