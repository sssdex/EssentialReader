/*
 * Inspect the actual APK, using the profgen bundled in AGP 9.5.3.
 * Usage: java -cp <agp-and-kotlin-classpath> scripts/VerifyEinkProfile.java APK RULES MAPPING
 */
import com.android.tools.profgen.Apk;
import com.android.tools.profgen.ArtProfileKt;
import com.android.tools.profgen.DexFile;
import com.android.tools.profgen.DexFileParserKt;
import com.android.tools.profgen.HumanReadableProfileKt;
import com.android.tools.profgen.ObfuscationMapKt;
import java.io.File;
import java.util.ArrayList;
import java.util.zip.ZipFile;

class VerifyEinkProfile {
    public static void main(String[] args) throws Exception {
        if (args.length != 3) throw new IllegalArgumentException("Expected APK, rules, mapping.txt");
        var rules = HumanReadableProfileKt.HumanReadableProfile(new File(args[1]), message -> {
            throw new IllegalArgumentException(message);
        });
        var mapping = ObfuscationMapKt.ObfuscationMap(new File(args[2]));
        try (var apk = new ZipFile(args[0])) {
            var dexFiles = new ArrayList<DexFile>();
            for (int i = 1; ; i++) {
                var entry = apk.getEntry("classes" + (i == 1 ? "" : i) + ".dex");
                if (entry == null) break;
                try (var input = apk.getInputStream(entry)) {
                    dexFiles.addAll(DexFileParserKt.parseDexFiles(input, i - 1));
                }
            }
            var expected = ArtProfileKt.ArtProfile(rules, mapping, new Apk(dexFiles, "base.apk"));
            var baseline = apk.getEntry("assets/dexopt/baseline.prof");
            var metadata = apk.getEntry("assets/dexopt/baseline.profm");
            if (baseline == null || metadata == null || metadata.getSize() <= 0) {
                throw new IllegalStateException("Missing baseline profile or metadata");
            }
            try (var stream = apk.getInputStream(baseline)) {
                var actual = ArtProfileKt.ArtProfile(stream);
                int required = 0, included = 0, types = 0, includedTypes = 0;
                for (var dex : expected.getProfileData().entrySet()) {
                    var wanted = dex.getValue();
                    required += wanted.getMethods().size();
                    types += wanted.getTypeIndexes().size();
                    for (var part : actual.getProfileData().entrySet()) {
                        if (part.getKey().getDexChecksum() != dex.getKey().getDexChecksum()) continue;
                        for (int id : wanted.getMethods().keySet()) {
                            if (part.getValue().getMethods().containsKey(id)) {
                                included++;
                            } else {
                                var method = dex.getKey().getMethodPool$profgen().get(id);
                                System.err.println("Missing " + method.print(new StringBuilder()));
                            }
                        }
                        for (int id : wanted.getTypeIndexes()) {
                            if (part.getValue().getTypeIndexes().contains(id)) {
                                includedTypes++;
                            } else {
                                System.err.println("Missing " + dex.getKey().getTypePool$profgen().get(id));
                            }
                        }
                        break;
                    }
                }
                System.out.printf("profile=%d metadata=%d methods=%d/%d types=%d/%d%n",
                    baseline.getSize(), metadata.getSize(), included, required, includedTypes, types);
                if (required == 0 || included != required || types == 0 || includedTypes != types) {
                    throw new IllegalStateException("Incomplete E-Ink profile coverage");
                }
            }
        }
    }
}
