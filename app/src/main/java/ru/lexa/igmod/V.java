package ru.lexa.igmod;

import java.util.HashMap;
import java.util.Map;

/**
 * Obfuscated names per Instagram version.
 *
 * Whatever has a stable anchor (a string, an endpoint) is looked up through
 * DexKit. The rest is listed here: the code refers to names by how they are
 * called in 453.0.0.55.79, and this table translates them for 460.0.0.45.74.
 * To support another version, add another table.
 *
 * A wrong name is worse than a missing one: X.0abc from one version usually
 * exists in the next one too, as a completely different class.
 */
final class V {

    private V() {
    }

    private static final Map<String, String> MAP = new HashMap<>();
    private static boolean v460;

    /** Call before anything else touches the hooks: other classes keep names in static fields. */
    static void init(ClassLoader loader) {
        // 453 still has Media under its real name, 460 renamed it.
        boolean old = exists("com.instagram.feed.media.Media", loader);
        if (!old && MAP.isEmpty()) {
            v460 = true;
            fill460();
        }
        ModuleEntry.Log.i("names: table for " + (old ? "453" : "460"));
    }

    private static boolean exists(String name, ClassLoader loader) {
        try {
            Class.forName(name, false, loader);
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    static boolean is460() {
        return v460;
    }

    /** Class name; {@code name} is the 453 one. */
    static String c(String name) {
        String s = MAP.get(name);
        return s != null ? s : name;
    }

    /** Method of a class, both as named in 453. */
    static String m(String cls, String name) {
        String s = MAP.get(cls + "#" + name);
        return s != null ? s : name;
    }

    /** Field of a class, both as named in 453. */
    static String f(String cls, String name) {
        String s = MAP.get(cls + "." + name);
        return s != null ? s : name;
    }

    /** cls("453 class", "460 class", "#method", "new", ".field", "new", ...) */
    private static void cls(String from, String to, String... members) {
        MAP.put(from, to);
        for (int i = 0; i + 1 < members.length; i += 2) {
            MAP.put(from + members[i], members[i + 1]);
        }
    }

    private static void fill460() {
        // Models
        cls("com.instagram.feed.media.Media", "X.06xt");
        cls("com.instagram.user.model.User", "X.02ha");
        cls("com.instagram.user.model.UserCache", "X.02gw");
        cls("com.instagram.feed.media.MediaCache", "X.02hm");
        cls("X.02af", "X.02fv", ".A70", "A6O", ".A2H", "A2B", ".A1A", "A17"); // user dict
        cls("X.0AJg", "X.08GK", "#Dom", "Dge"); // comment / caption
        cls("RelationshipInfoDict", "RelationshipInfoDict", "#Hhj", "Hz1");

        // Analytics: request, header, response
        cls("X.09lZ", "X.0FsM");
        cls("X.03aF", "X.03ci");
        cls("X.00GK", "X.01dQ");

        // Direct
        cls("X.04wv", "X.05kf", "#A0F", "A0J"); // mutation queue
        cls("X.0B1C", "X.049I");
        cls("X.0QzM", "X.0Eq0", "#Has", "Hr8"); // message interactor
        cls("X.0WAH", "X.0nuj", "#CpZ", "CbT");
        cls("MessageIdentifier", "MessageIdentifier", ".A00", "A01");
        cls("X.0PmR", "X.0ifT", "#A03", "A02"); // message menu
        cls("X.0N1B", "X.0A4f");
        cls("X.0pSq", "X.0nAS", "#A02", "A06", ".A0Q", "A0X", ".A0U", "A0c", ".A0T", "A0a");
        cls("X.00NM", "X.00HC", "#CpP", "CbJ"); // message store
        cls("X.0MVR", "X.0dMW");
        cls("DirectVisualMessageViewerController", "DirectVisualMessageViewerController", ".A0V", "A0W");

        // Post, story and reel menus
        cls("X.07sP", "X.05uX");
        cls("X.0CP6", "X.0emo");
        cls("X.0Xvq", "X.0a85", "#A02", "A03");
        cls("X.0efU", "X.0eAo");
        cls("X.055f", "X.0EHM", ".A0x", "A10");

        // Comment menu
        cls("X.0IGm", "X.0CK0");
        cls("X.0G37", "X.0BUc", "#A09", "A0A");
        cls("X.0dzy", "X.0QQt");
        cls("X.0ulO", "X.0lpj", "#FGV", "FGU", "#C3d", "Bl8");

        // Stories
        cls("X.0ChZ", "X.05G1");
        cls("X.0KTj", "X.0Kn5", ".A00", "A02", ".A01", "A00", ".A02", "A03", ".A03", "A04",
                ".A06", "A07", ".A09", "A0A", ".A0B", "A0C");
        cls("ReelViewerFragment", "ReelViewerFragment", "#F31", "F0z", "#A1d", "A1w", "#G3W", "G8Z");
        MAP.put("X.0MhT.F5y", "X.0Nm2.F4G");
        MAP.put("X.052J.run", "X.0NtY.run");

        // Reels
        cls("X.03EV", "X.0HPk", "#A02", "A03");
        cls("X.04AJ", "X.04sa", "#A0B", "A0C");
        cls("X.0SWX", "X.0RC0", "#HME", "Hb5", ".A03", "A06");
        cls("X.04MW", "X.0DSn", "#AWH", "ANu", "#Hap", "Hr5");

        // Share sheet
        cls("X.0K0n", "X.0HrE", "#A0l", "A0n");
        cls("X.0PmN", "X.0MXQ");
        cls("X.0O4E", "X.0JNG");
        cls("DirectShareSheetFragment", "DirectShareSheetFragment", "#GGU", "A0L");
        cls("PendingRecipient", "PendingRecipient", ".A0F", "A0G");

        // Everything else
        cls("X.0cQ2", "X.0CDI"); // location prompt
        cls("X.0rNc", "X.0s0D", "#Ew4", "EtJ");
        cls("X.0P90", "X.0S97");
        cls("X.07Pz", "X.01n9"); // FBNS host
        cls("InstagramMainActivity", "InstagramMainActivity", "#A2b", "A2v", ".A08", "A0B");
        cls("X.06Fa", "X.013Z", "#A0e", "A0h", "#A0C", "A0E"); // developer preferences
    }
}
