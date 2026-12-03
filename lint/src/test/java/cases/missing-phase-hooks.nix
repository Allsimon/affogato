{ stdenv }:
stdenv.mkDerivation {
  pname = "example";
  version = "1.0";

  installPhase = ''
    mkdir -p $out/bin
    cp example $out/bin/
  '';

  # Only the missing call is added.
  buildPhase = ''
    runHook preBuild
    make
  '';

  checkPhase = ''
    runHook preCheck
    make check
    runHook postCheck
  '';

  # A one-line string becomes an indented one.
  configurePhase = "./configure --prefix=$out";
  fixupPhase = ''true'';

  # The closing quotes go to a line of their own.
  unpackPhase = ''
    tar xf $src
    chmod -R u+w .'';

  # So does the text after the opening quotes.
  installCheckPhase = ''$out/bin/example --version
    $out/bin/example --help
  '';

  # Not fixed: an escape means something else in an indented string.
  distPhase = "printf 'done\\n'";
}
