package com.clayarena;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Who meets whom in the 1v1s of a fight card. Every possible pair gets a score of four weights: paid first, then
 * overheal, then damage, each as strong as the lesser of the two (so payers meet payers and the strong meet the strong), and a
 * grudge from the chat, which outweighs the three together. The rest of the card (at least cfg.matchLineFights) belongs to whoever
 * is first in line, paid or not; the weights pick their opponent among the next cfg.matchLineLook. No Minecraft classes, so it can be tried outside the game.
 */
public final class Matchmaker {
    /** coins: gifts of this stream. damage: what the next blow would do. last: who they fought last (null = nobody). */
    public record Soldier(String id, long coins, double overheal, double damage, String last) {}

    /** paid, overheal, damage, grudge: what each weight gave. */
    public record Pick(Soldier a, Soldier b, double paid, double overheal, double damage, double grudge, boolean fromLine) {
        public double score() { return paid + overheal + damage + grudge; }
    }

    /** Only so many of the strongest are compared with each other, so a pool of thousands costs nothing. */
    private static final int COMPARED = 60;

    private final Rivals rivals;
    private final ArenaConfig cfg;
    private final long now;

    public Matchmaker(Rivals rivals, ArenaConfig cfg, long now) {
        this.rivals = rivals;
        this.cfg = cfg;
        this.now = now;
    }

    /** 0 below least, 0.5 from there on, rising to 1 at full (by powers of ten, so one giant doesn't make everybody else equal). */
    static double share(double x, double least, double full) {
        if (!(x >= least)) return 0;
        return 0.5 + 0.5 * Math.min(1, Math.log(x / least) / Math.log(Math.max(2, full / least)));
    }

    private double paid(Soldier s) { return cfg.matchPaidWeight * share(s.coins, 1, cfg.matchPaidFull); }

    private double overheal(Soldier s) { return cfg.matchOverhealWeight * share(s.overheal, 10, cfg.matchOverhealFull); }

    private double damage(Soldier s) { return cfg.matchDamageWeight * share(s.damage, 100, cfg.matchDamageFull); }

    private Pick pick(Soldier a, Soldier b, Map<String, Double> grudges, boolean fromLine) {
        return new Pick(a, b, Math.min(paid(a), paid(b)), Math.min(overheal(a), overheal(b)), Math.min(damage(a), damage(b)),
                cfg.matchGrudgeWeight * grudges.getOrDefault(Rivals.key(a.id, b.id), 0.0), fromLine);
    }

    private static Set<String> ids(Collection<Soldier> l) {
        Set<String> s = new HashSet<>();
        for (Soldier x : l) s.add(x.id);
        return s;
    }

    /** n fights from the line (first in line first). */
    public List<Pick> singles(List<Soldier> line, int n) { return singles(line, n, Set.of()); }

    /** sure: they get a fight in any case (the crew moved them up there), before the first in line; grudges and payers keep the other places. */
    public List<Pick> singles(List<Soldier> line, int n, Set<String> sure) {
        List<Soldier> left = new ArrayList<>(line);
        List<Pick> out = new ArrayList<>();
        int forLine = Math.min(Math.max(0, cfg.matchLineFights), n / 2), grudges = 0;
        forLine = Math.max(forLine, Math.min(n, sure.size()));
        while (out.size() < n - forLine && left.size() >= 2) {
            Pick best = best(left, grudges < cfg.cardRivalFights);
            if (best == null) break;
            if (best.grudge > 0) grudges++;
            out.add(best);
            left.remove(best.a);
            left.remove(best.b);
        }
        while (out.size() < n && left.size() >= 2) {
            for (int i = 1; i < left.size() && !sure.contains(left.get(0).id); i++) if (sure.contains(left.get(i).id)) left.add(0, left.remove(i));
            int look = Math.min(left.size(), 1 + Math.max(1, cfg.matchLineLook));
            Pick p = opponent(left.get(0), left.subList(1, look), true);
            out.add(p);
            left.remove(p.a);
            left.remove(p.b);
        }
        return out;
    }

    /** The pair with the highest score of all payers and grudges, null if there is none. Strength alone takes nobody's place in line: it decides who they meet. */
    private Pick best(List<Soldier> left, boolean withGrudges) {
        Map<String, Double> g = rivals.grudges(ids(left), cfg, now);
        Pick best = null;
        if (withGrudges && !g.isEmpty()) {
            Map<String, Soldier> by = new java.util.HashMap<>();
            for (Soldier s : left) by.put(s.id, s);
            for (String k : g.keySet()) {
                String[] two = k.split("\n", 2);
                Pick p = pick(by.get(two[0]), by.get(two[1]), g, false);
                if (best == null || p.score() > best.score()) best = p;
            }
        }
        List<Soldier> strong = new ArrayList<>(left);
        strong.removeIf(s -> paid(s) <= 0);
        strong.sort(Comparator.comparingDouble((Soldier s) -> -(paid(s) + overheal(s) + damage(s))));
        if (strong.size() > COMPARED) strong = strong.subList(0, COMPARED);
        for (int i = 0; i < strong.size(); i++) for (int j = i + 1; j < strong.size(); j++) {
            Soldier a = strong.get(i), b = strong.get(j);
            if (rested(a, b)) {
                Pick p = pick(a, b, g, false);
                if (p.grudge > 0 && !withGrudges || p.paid <= 0 && p.grudge <= 0) continue;
                if (best == null || p.score() > best.score()) best = p;
            }
        }
        return best;
    }

    private boolean rested(Soldier a, Soldier b) { return !b.id.equals(a.last) && !a.id.equals(b.last) && !rivals.resting(a.id, b.id, now); }

    /** Who of these fights them: the highest score, else the next one; nobody they met a short while ago if anyone else is there. */
    public Pick opponent(Soldier of, List<Soldier> from, boolean fromLine) {
        Set<String> here = ids(from);
        here.add(of.id);
        Map<String, Double> g = rivals.grudges(here, cfg, now);
        Pick best = null;
        for (Soldier o : from) {
            if (!rested(of, o)) continue;
            Pick p = pick(of, o, g, fromLine);
            if (best == null || p.score() > best.score()) best = p;
        }
        if (best != null) return best;
        for (Soldier o : from) if (!o.id.equals(of.last)) return pick(of, o, Map.of(), fromLine);
        return pick(of, from.get(0), Map.of(), fromLine);
    }
}
