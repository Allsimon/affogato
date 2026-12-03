{ stdenv }:
stdenv.mkDerivation {
  pname = "example";
  version = "1.0";

  installPhase = ''
    runHook preInstall

    mkdir -p $out/bin
    cp example $out/bin/

    runHook postInstall
  '';

  # Only the missing call is added.
  buildPhase = ''
    runHook preBuild
    make

    runHook postBuild
  '';

  checkPhase = ''
    runHook preCheck
    make check
    runHook postCheck
  '';

  # A one-line string becomes an indented one.
  configurePhase = ''
    runHook preConfigure

    ./configure --prefix=$out

    runHook postConfigure
  '';
  fixupPhase = ''
    runHook preFixup

    true

    runHook postFixup
  '';

  # Not fixed: an escape means something else in an indented string.
  distPhase = "printf 'done\\n'";
}
