#!/usr/bin/env python3
"""Generate Countries.java from the Mini App country data (read-only source)."""
import json, pathlib
root = pathlib.Path(__file__).resolve().parent.parent
src = (root.parent / "dist" / "countries.js").read_text(encoding="utf-8")
arr = json.loads(src[src.index("["):src.rindex("]") + 1])
def esc(s): return s.replace("\\", "\\\\").replace('"', '\\"')
rows = ",\n        ".join(
    '{"%s", "%s", "%s", "%s"}' % (esc(c["iso"]), esc(c["name"]), esc(c["code"]), esc(c["flag"]))
    for c in arr)
out = """package com.venombanchecker.app;

/** Country data generated from dist/countries.js by tools/gen_countries.py. Do not edit by hand. */
final class Countries {
    // iso, name, dial code, flag
    static final String[][] ALL = {
        %s
    };

    private Countries() {}

    static String[] byIso(String iso) {
        if (iso != null) {
            for (String[] c : ALL) if (c[0].equalsIgnoreCase(iso)) return c;
        }
        return byIso("NG");
    }

    /** Longest dial-code prefix match for an international digit string, or null. */
    static String[] detect(String digits) {
        String[] best = null;
        for (String[] c : ALL) {
            if (digits.startsWith(c[2]) && digits.length() - c[2].length() >= 5) {
                if (best == null || c[2].length() > best[2].length()) best = c;
            }
        }
        return best;
    }
}
""" % rows
dest = root / "src/com/venombanchecker/app/Countries.java"
dest.write_text(out, encoding="utf-8")
print("wrote", dest, len(arr), "countries")
