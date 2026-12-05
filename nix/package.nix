{
  lib,
  stdenv,
  jdk25_headless,
  graalvmPackages,
  buildNpmPackage,
  importNpmLock,
  esbuild,
  fetchurl,
  installShellFiles,
  linkFarm,
  nodejs,
  runCommand,
  makeWrapper,
  unzip,
  nix,
  nix-gitignore,
}:
let
  jdk = jdk25_headless;

  # A flake only sees tracked files, devenv the whole working tree.
  # nix-gitignore.gitignoreSource returns a string, which lib.fileset rejects.
  gitignored = lib.fileset.fromSource (
    lib.cleanSourceWith {
      src = ../.;
      filter = nix-gitignore.gitignoreFilterPure (_: _: true) (nix-gitignore.withGitignoreFile [ ]
        ../.
      ) ../.;
    }
  );

  sources =
    paths:
    lib.fileset.toSource {
      root = ../.;
      fileset = lib.fileset.intersection gitignored (
        lib.fileset.unions (
          [
            ../build/jenesis
            ../build.jenesis
            ../jenesis.properties
            ../cli/src/main
            ../evaluator/src/main
            ../format/src/main
            ../language/src/main
            ../lint/src/main
            ../lsp/src/main
            ../parser/src/main
            ../store/src/main
            ../update/src/main
          ]
          ++ paths
        )
      );
    };
  testPaths = [
    ../language/src/test
    ../cli/src/test
    ../format/src/test
    ../lint/src/test
    ../lsp/src/test
    ../parser/src/test
  ];
  docPaths = [
    ../docs
    ../jenesis.plugins.pin.properties
  ];
  testSrc = sources testPaths;

  deps = import ./pins.nix { inherit lib fetchurl linkFarm; } ../.;

  offline = ''
    export HOME=$TMPDIR MAVEN_REPOSITORY_LOCAL=$TMPDIR/maven JENESIS_REPOSITORY_LOCAL=$TMPDIR/modules
    cp -rL ${deps}/maven $MAVEN_REPOSITORY_LOCAL
    cp -rL ${deps}/modules $JENESIS_REPOSITORY_LOCAL
    chmod -R u+w $MAVEN_REPOSITORY_LOCAL $JENESIS_REPOSITORY_LOCAL
  '';

  tests = stdenv.mkDerivation {
    name = "affogato-tests";

    __structuredAttrs = true;
    strictDeps = true;
    src = testSrc;
    nativeBuildInputs = [ jdk ];
    buildPhase = ''
      runHook preBuild
      ${offline}
      java -Djenesis.make.mode=source -Djenesis.repository.offline=true -Djenesis.dependency.pin=strict -Djenesis.documentation.asciidoctor=false \
        build/jenesis/Make.java
      runHook postBuild
    '';
    outputs = [
      "out"
      "coverage"
    ];
    installPhase = ''
      runHook preInstall
      touch $out
      cp -r target/build/modules/compose/module/*/produce/assemble/observed/observations/jacoco/report/output/reports/jacoco $coverage
      runHook postInstall
    '';
  };

  # Checks that the files tools/generator derives from the code and test data are up to date.
  generated = stdenv.mkDerivation {
    name = "affogato-generated";

    __structuredAttrs = true;
    strictDeps = true;
    src = sources [
      ../tools/generator/src/main
      ../language/src/test/java/lang
      ../language/src/test/java/tvix
      ../language/src/test/java/lang-skip.txt
      ../lint/src/test/java/cases
      ../vendir.yml
      ../flake.lock
      ../docs/cli
      ../docs/_lang-tests.adoc
      ../docs/_lint-rules.adoc
      ../format/_versions.adoc
      ../web/playground/examples.js
    ];
    nativeBuildInputs = [
      jdk
      nix
    ];
    buildPhase = ''
      runHook preBuild
      ${offline}
      java -Djenesis.make.mode=source -Djenesis.repository.offline=true -Djenesis.dependency.pin=strict -Djenesis.test.skip=true \
        -Djenesis.documentation.asciidoctor=false -Djenesis.execute.module=tools/generator/src/main/java build/jenesis/Execute.java --check
      runHook postBuild
    '';
    installPhase = ''
      runHook preInstall

      touch $out

      runHook postInstall
    '';
  };

  docs = stdenv.mkDerivation {
    name = "affogato-docs";

    __structuredAttrs = true;
    strictDeps = true;
    src = sources docPaths;
    nativeBuildInputs = [ jdk ];
    buildPhase = ''
      runHook preBuild
      ${offline}
      java -Djenesis.make.mode=source -Djenesis.repository.offline=true -Djenesis.dependency.pin=strict -Djenesis.test.skip=true \
        build/jenesis/Make.java stage
      runHook postBuild
    '';
    installPhase = ''
      runHook preInstall
      cp -r target/stage/project/output/docs $out
      runHook postInstall
    '';
  };

  # The formatter, linter, language server analysis and evaluator as a Maven repository, for the IntelliJ plugin (Allsimon/devenv-intellij) to build against.
  mavenRepo = stdenv.mkDerivation {
    name = "affogato-maven-repo";

    __structuredAttrs = true;
    strictDeps = true;
    src = lib.fileset.toSource {
      root = ../.;
      fileset = lib.fileset.unions [
        ../build/jenesis
        ../build.jenesis
        ../jenesis.properties
        ../evaluator/src/main
        ../format/src/main
        ../language/src/main
        ../lint/src/main
        ../lsp/src/main
        ../parser/src/main
        ../store/src/main
        ../update/src/main
      ];
    };
    nativeBuildInputs = [ jdk ];
    buildPhase = ''
      runHook preBuild
      ${offline}
      java -Djenesis.make.mode=source -Djenesis.repository.offline=true -Djenesis.dependency.pin=strict -Djenesis.test.skip=true \
        -Djenesis.documentation.asciidoctor=false build/jenesis/Make.java stage/maven
      runHook postBuild
    '';
    installPhase = ''
      runHook preInstall
      mkdir -p $out/org/affogato
      cp -r target/stage/maven/output/org/affogato/{org.affogato,org.affogato.parser,org.affogato.format,org.affogato.lint,org.affogato.store,org.affogato.lsp,org.affogato.evaluator,org.affogato.update} $out/org/affogato
      runHook postInstall
    '';
  };

  # Builds only the package step of a module, and so only the modules it requires.
  package =
    module: profile:
    lib.optionalString (profile != null) "-Djenesis.make.profiles=${profile} "
    + "build/jenesis/Make.java build/modules/compose/module/package-module-${module}+src+main+java";
  output = module: "target/build/modules/compose/module/package-module-${module}+src+main+java";

  # picocli's script works in zsh only through bashcompinit, so the zsh function sources it.
  # Completion runs with NO_aliases, so its compopt alias does not expand.
  completions = ''
    $out/bin/affogato generate-completion > affogato.bash
    cat > _affogato <<EOF
    #compdef affogato
    compopt() { :; }
    source $out/share/bash-completion/completions/affogato.bash
    _bash_complete -F _complete_affogato -o default
    EOF
    installShellCompletion affogato.bash _affogato
  '';

  jvm =
    {
      pname,
      module,
      src,
      meta,
    }:
    stdenv.mkDerivation {
      __structuredAttrs = true;
      strictDeps = true;

      inherit pname src meta;
      version = "0.1.0";

      nativeBuildInputs = [
        jdk
        installShellFiles
        makeWrapper
        unzip
      ];

      buildPhase = ''
        runHook preBuild
        ${offline}
        java -Djenesis.make.mode=source -Djenesis.repository.offline=true -Djenesis.dependency.pin=strict -Djenesis.test.skip=true \
          -Djenesis.documentation.asciidoctor=false ${package module null}
        runHook postBuild
      '';

      installPhase = ''
        runHook preInstall
        mkdir -p $out/share/affogato
        unzip -q ${output module}/bundle/output/bundle/bundle.zip jars/'*' application.unix.args -d $out/share/affogato
        sed -i -E "s#([\":])jars/#\1$out/share/affogato/jars/#g" $out/share/affogato/application.unix.args
        makeWrapper ${jdk}/bin/java $out/bin/affogato --add-flags @$out/share/affogato/application.unix.args
        ${completions}
        runHook postInstall
      '';
    };

  native =
    {
      pname,
      module,
      profile,
      src,
      meta,
    }:
    stdenv.mkDerivation {
      __structuredAttrs = true;
      strictDeps = true;

      inherit pname src;
      version = "0.1.0";

      nativeBuildInputs = [
        graalvmPackages.graalvm-ce-musl
        installShellFiles
      ];

      buildPhase = ''
        runHook preBuild
        ${offline}
        java -Djenesis.make.mode=source -Djenesis.repository.offline=true -Djenesis.dependency.pin=strict -Djenesis.test.skip=true \
          -Djenesis.documentation.asciidoctor=false ${package module profile}
        runHook postBuild
      '';

      installPhase = ''
        runHook preInstall
        install -Dm755 ${output module}/native-image/output/native/org.affogato.${module} $out/bin/affogato
        ${completions}
        runHook postInstall
      '';

      meta = meta // {
        description = meta.description + ", as a native image";
      };
    };

  cli = {
    pname = "affogato";
    module = "cli";
    src = sources [ ];
    meta = {
      description = "Nix language implementation in Java: evaluator, formatter, linter and language server";
      mainProgram = "affogato";
      platforms = lib.platforms.linux;
    };
  };

  playgroundServer = stdenv.mkDerivation {
    pname = "affogato-playground-server";
    version = "0.1.0";

    __structuredAttrs = true;
    strictDeps = true;
    src = sources [
      ../web/src/main
      ../plugins
      ../jenesis.plugins.properties
      ../jenesis.plugins.pin.properties
    ];
    nativeBuildInputs = [ jdk ];
    buildPhase = ''
      runHook preBuild
      ${offline}
      java -Djenesis.make.mode=source -Djenesis.repository.offline=true -Djenesis.dependency.pin=strict -Djenesis.test.skip=true \
        -Djenesis.documentation.asciidoctor=false ${package "web" null}
      runHook postBuild
    '';
    installPhase = ''
      runHook preInstall
      install -Dm644 ${output "web"}/custom/teavm/delegate/teavm/output/javascript/affogato.js $out/affogato.js
      runHook postInstall
    '';
    meta = {
      description = "The language server of affogato compiled to JavaScript by TeaVM";
      platforms = lib.platforms.all;
    };
  };

  playground = buildNpmPackage {
    pname = "affogato-playground";
    version = "0.1.0";

    __structuredAttrs = true;
    src = lib.fileset.toSource {
      root = ../web/playground;
      fileset = lib.fileset.unions [
        ../web/playground/index.html
        ../web/playground/main.js
        ../web/playground/examples.js
        ../web/playground/kcgi.nix
        ../web/playground/public/server.js
        ../web/playground/build.sh
        ../web/playground/package.json
        ../web/playground/package-lock.json
      ];
    };
    npmDeps = importNpmLock {
      package = lib.importJSON ../web/playground/package.json;
      packageLock = lib.importJSON ../web/playground/package-lock.json;
    };
    inherit (importNpmLock) npmConfigHook;
    nativeBuildInputs = [ esbuild ];
    dontNpmBuild = true;
    buildPhase = ''
      runHook preBuild
      ./build.sh dist
      runHook postBuild
    '';
    installPhase = ''
      runHook preInstall
      cp -r dist $out
      install -Dm644 ${playgroundServer}/affogato.js $out/affogato.js
      runHook postInstall
    '';
    meta = {
      description = "Monaco editing Nix in the browser with the language server of affogato";
      platforms = lib.platforms.all;
    };
  };

  playgroundTests = runCommand "affogato-playground-tests" { nativeBuildInputs = [ nodejs ]; } ''
    node ${../web/check.cjs} ${playgroundServer}/affogato.js ${../format/src/test/java} ${../lint/src/test/java/cases} | tee $out
  '';

  # The website published to GitHub Pages: the documentation, with the playground under playground/.
  site = runCommand "affogato-site" { } ''
    cp -r ${docs} $out
    chmod u+w $out
    cp -r ${playground} $out/playground
  '';
in
(jvm cli).overrideAttrs {
  passthru = {
    inherit
      deps
      generated
      tests
      docs
      mavenRepo
      playground
      playgroundTests
      site
      ;
    native = native (
      cli
      // {
        pname = "affogato-native";
        profile = "native";
      }
    );
  };
}
