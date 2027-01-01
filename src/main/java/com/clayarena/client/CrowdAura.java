package com.clayarena.client;

import com.clayarena.FxNet;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Whose aura is seen from far away. One list for real soldiers and for people in the crowd together. */
final class CrowdAura {
    private CrowdAura() {}

    static final int MOST = 12;
    /** With less than this never; far above the others: this many times the middle one's power. */
    private static final double LEAST = 1_000_000, ABOVE = 20;
    private static Set<Integer> last = Set.of();

    /** Their numbers, the strongest first. Compared with the others, because power has no upper end. */
    static List<Integer> pick(Collection<FxNet.Glow> all) {
        List<FxNet.Glow> l = new ArrayList<>();
        for (FxNet.Glow g : all) if (g != null && g.power() >= 1) l.add(g);
        l.sort(Comparator.comparingDouble((FxNet.Glow g) -> -power(g)).thenComparingInt(FxNet.Glow::entity));
        List<Integer> out = new ArrayList<>();
        double middle = l.isEmpty() ? 0 : l.get(l.size() / 2).power();
        for (FxNet.Glow g : l) {
            if (out.size() >= MOST) break;
            if (power(g) >= LEAST && (out.size() < 5 || power(g) >= ABOVE * middle)) out.add(g.entity());
        }
        last = new HashSet<>(out);
        return out;
    }

    /** Who had it keeps it a little longer, so that two about as strong do not take turns. */
    private static double power(FxNet.Glow g) { return g.power() * (last.contains(g.entity()) ? 1.25 : 1); }
}
