package org.affogato.cli;

import org.affogato.lint.Linter;
import picocli.CommandLine.Command;

@Command(name = "fix", description = "Apply the linter's fixes to Nix files in place, then format them.")
public final class Fix extends Rewrite {
    @Override
    String rewrite(String src) {
        String fixed = Linter.fix(src);
        String formatted = style.format(fixed);
        if (formatted.equals(fixed)) return formatted;
        // Some fixes need each binding on a line of its own, as phase-order does.
        String again = Linter.fix(formatted);
        return again.equals(formatted) ? formatted : style.format(again);
    }

    @Override
    String verb() {
        return "fixed";
    }
}
