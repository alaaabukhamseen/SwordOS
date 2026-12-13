package os.sword.launcher;

public final class SearchCheck {
    private static void check(String query, String expected) {
        String result = Search.calculate(query);
        if (!java.util.Objects.equals(result, expected))
            throw new AssertionError(query + " returned " + result);
    }

    public static void main(String[] args) {
        check("camera", null);
        check("آلة", null);
        check("12", null);
        check(" - 12", null);
        check("(3)", null);
        check("-(3)", "-3");
        check("+2", "2");
        check("1+", null);
        check("1/0", null);
        check("2 ^ 3 ^ 2", "512");
        check("1,5 × (4 ÷ 2)", "3");
        if (args.length > 0 && args[0].equals("limits")) {
            check("-".repeat(8192) + "1", null);
            check("(0.1^999)^999", null);
            check("(0.1^999)*(0.1^999)", null);
        }
        String[] queries = {"c", "ca", "cam", "camera", "آلة", "s", "se", "settings",
                            "1", "12", "12+", "12+3"};
        for (int pass = 0; pass < 6; pass++) {
            int hits = 0;
            long start = System.nanoTime();
            for (int i = 0; i < 1000; i++)
                for (String query : queries)
                    if (Search.calculate(query) != null) hits++;
            if (hits != 1000) throw new AssertionError(hits);
            System.out.println((System.nanoTime() - start) / 1000000 + " ms");
        }
    }
}
