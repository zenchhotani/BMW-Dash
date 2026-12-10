import com.zen.bmwdash.core.*;
import java.util.*;
public class CoreTest {
    static int fails = 0;
    static void check(String n, boolean ok) { System.out.println((ok ? "ok   " : "FAIL ") + n); if (!ok) fails++; }
    static final int W = 480, H = 270;
    static int[] g; static boolean[] y;
    static Random rnd = new Random(1);
    static void road() { g = new int[W*H]; y = new boolean[W*H]; for (int i = 0; i < g.length; i++) g[i] = 70 + rnd.nextInt(14); }
    static void line(float xb, float xv, boolean yel, boolean dashed) {
        float hz = .5f, yb = .9f;
        for (int r = (int)(H*hz)+2; r < H; r++) {
            float yn = (float)r/H, x = xv + (xb-xv)*(yn-hz)/(yb-hz);
            float depth = 1f/(yn-hz);
            if (dashed && ((int)(depth*1.6f)) % 2 == 1) continue;
            int half = Math.max(1, (int)((yn-hz)*7));
            for (int c = (int)(x*W)-half; c <= (int)(x*W)+half; c++) if (c >= 0 && c < W) { g[r*W+c] = yel ? 150 : 205; y[r*W+c] = yel; }
        }
    }
    static int[] lamp(int color, int row) {
        int[] a = new int[20*50]; java.util.Arrays.fill(a, 0xFF181818);
        for (int r = row; r < row + 6; r++) for (int c = 7; c < 13; c++) a[r*20+c] = color;
        return a;
    }
    static void faint(float xb) {
        float hz = .5f, yb = .9f;
        for (int r = (int)(H*hz)+2; r < H; r++) {
            float yn = (float)r/H, x = .5f + (xb-.5f)*(yn-hz)/(yb-hz);
            int half = Math.max(1, (int)((yn-hz)*7));
            for (int c = (int)(x*W)-half; c <= (int)(x*W)+half; c++) if (c >= 0 && c < W) g[r*W+c] += 20;
        }
    }
    /** box of a 1.85 x 4.5 x 1.55 m car, x right and z ahead, with the default camera, side included */
    static Detection seen(float x, float z) {
        float f = .65f, a = 9f / 16f, hz = .5f, c = .5f, h = 1.25f;
        float l = 9, r = -9;
        for (float dx : new float[]{-.925f, .925f}) for (float dz : new float[]{0, 4.5f}) {
            float u = c + f * (x + dx) / (z + dz); l = Math.min(l, u); r = Math.max(r, u);
        }
        float bottom = hz + f * h / z / a, top = bottom - f * 1.55f / z / a;
        return new Detection("car", .8f, l, top, r, bottom);
    }

    static Track car(int id, float distance, float lateral, float rate) {
        Track c = new Track(); c.id = id; c.label = "car"; c.hits = 20; c.distance = distance; c.lateral = lateral; c.rangeRate = rate; c.motion = Track.MOVING; c.pathX = lateral; c.inPath = Math.abs(lateral) < 1.5f; return c;
    }
    public static void main(String[] a) throws Exception {
        LaneDetector d = new LaneDetector();
        for (float shift : new float[]{0f, -.12f, .12f}) {
            road(); line(.18f+shift, .5f, true, false); line(.82f+shift, .5f, false, false);
            line(-.45f+shift, .5f, false, true); line(1.45f+shift, .5f, false, true);
            LaneDetector.Result r = d.detect(g, y, W, H, .5f, .9f, .5f);
            check("both lines shift " + shift, r.left != null && r.right != null);
            if (r.left != null && r.right != null) {
                System.out.printf("     L %.3f R %.3f yellow %.2f support %.2f/%.2f%n", r.left.x(.9f), r.right.x(.9f), r.left.yellowFraction, r.left.support, r.right.support);
                check("left accurate", Math.abs(r.left.x(.9f) - (.18f+shift)) < .04);
                check("right accurate", Math.abs(r.right.x(.9f) - (.82f+shift)) < .04);
                check("left yellow", r.left.yellowFraction > .5 && r.right.yellowFraction < .2);
            }
            LaneState s = new LaneState();
            for (int t = 0; t <= 5000; t += 100) s.update(d.detect(g, y, W, H, .5f, .9f, .5f), t, .5f, .9f);
            LaneState.Position want = shift == 0 ? LaneState.Position.CENTERED : shift < 0 ? LaneState.Position.DRIFT_RIGHT : LaneState.Position.DRIFT_LEFT;
            // negative shift: lane moved left in frame, so car sits right of centre
            if (Math.abs(shift) == .12f) check("position " + s.position + " offset " + s.offset, Math.abs(s.offset - (-shift/.64f)) < .08);
            else check("centered", s.position == want);
            check("leftmost " + s.type, s.type == LaneState.LaneType.LEFTMOST);
        }
        road(); line(.18f, .5f, false, true); line(.82f, .5f, false, false);
        LaneState s = new LaneState();
        for (int t = 0; t <= 5000; t += 100) s.update(d.detect(g, y, W, H, .5f, .9f, .5f), t, .5f, .9f);
        System.out.println("     dashed/solid support " + s.leftSolid + " " + s.rightSolid);
        check("rightmost " + s.type, s.type == LaneState.LaneType.RIGHTMOST);
        road(); line(.18f, .5f, false, true); line(.82f, .5f, false, true);
        s = new LaneState();
        for (int t = 0; t <= 5000; t += 100) s.update(d.detect(g, y, W, H, .5f, .9f, .5f), t, .5f, .9f);
        check("middle " + s.type, s.type == LaneState.LaneType.MIDDLE);
        road(); int found = 0; for (int i = 0; i < 20; i++) { road(); LaneDetector.Result r = d.detect(g, y, W, H, .5f, .9f, .5f); if (r.left != null || r.right != null) found++; }
        check("no lanes on blank road " + found, found == 0);

        // car approaching from 30 m at 5 m/s
        Tracker tk = new Tracker(); List<Track> out = null;
        for (int t = 0; t <= 3000; t += 100) {
            float m = 30 - 5*t/1000f, w = tk.focal*1.85f/m, b = .5f + tk.focal*1.25f/m/tk.aspect;
            out = tk.update(List.of(new Detection("car", .9f, .5f-w/2, b-w*1.4f, .5f+w/2, b)), t, null);
        }
        Track l = out.get(0);
        System.out.println("     dist " + l.distance + " rate " + l.rangeRate);
        check("lead", l.lead && out.size() == 1);
        check("distance", Math.abs(l.distance - 15) < 2.5);
        check("rate", Math.abs(l.rangeRate + 5) < 1.2);
        Advisor.Input in = new Advisor.Input(); in.speed = 20; in.lead = l; l.distance = 12; l.rangeRate = -6;
        Safety safe = new Safety(); Safety.Event ev = null; l.hits = 20;
        for (int t = 0; t <= 600; t += 100) { Safety.Input si = new Safety.Input(); si.t = t; si.speed = 20; si.seeing = true; si.tracks = List.of(l); ev = safe.update(si); }
        check("brake", ev != null && ev.code.equals("brake") && ev.level == Advisor.DANGER);
        l.rangeRate = 0; l.distance = 40;
        for (int t = 5000; t <= 8000; t += 100) { Safety.Input si = new Safety.Input(); si.t = t; si.speed = 20; si.seeing = true; si.tracks = List.of(l); ev = safe.update(si); }
        check("quiet when steady", ev == null);
        Safety s2 = new Safety(); l.distance = 6;
        for (int t = 0; t <= 9000; t += 100) { Safety.Input si = new Safety.Input(); si.t = t; si.speed = 0; si.seeing = true; si.tracks = List.of(l); l.distance = t < 6000 ? 6 : 11; ev = s2.update(si); if (ev != null) break; }
        check("traffic moving", ev != null && ev.code.equals("go"));
        Track person = new Track(); person.label = "person"; person.hits = 5; person.confirmed = true; person.distance = 12; person.lateral = .3f; person.pathX = .3f;
        Safety.Input pi = new Safety.Input(); pi.t = 100; pi.speed = 12; pi.seeing = true; pi.tracks = List.of(person);
        ev = new Safety().update(pi); check("person in path", ev != null && ev.level == Advisor.DANGER);
        person.confirmed = false;
        check("unconfirmed person is quiet", new Safety().update(pi) == null);
        Detection walker = new Detection("person", .72f, .48f, .45f, .53f, .70f);
        check("real person shape", RoadUserFilter.plausible(walker, .5f, 9f / 16f, true));
        check("huge person box rejected", !RoadUserFilter.plausible(new Detection("person", .8f, .2f, .2f, .55f, .9f), .5f, 9f / 16f, true));
        check("weak person rejected", !RoadUserFilter.plausible(new Detection("person", .4f, .48f, .45f, .53f, .70f), .5f, 9f / 16f, false));
        check("floating dog rejected", !RoadUserFilter.plausible(new Detection("dog", .8f, .4f, .2f, .46f, .3f), .5f, 9f / 16f, false));
        check("cars not filtered", RoadUserFilter.plausible(new Detection("car", .34f, .4f, .2f, .46f, .3f), .5f, 9f / 16f, true));
        int[] night = new int[100 * 100]; java.util.Arrays.fill(night, 0xFF202020);
        check("dark box is not glare", !RoadUserFilter.glare(night, 100, 100, walker));
        for (int r = 45; r < 58; r++) for (int c = 48; c < 53; c++) night[r * 100 + c] = 0xFFFFFFFF;
        check("headlight is glare", RoadUserFilter.glare(night, 100, 100, walker));
        Tracker blink = new Tracker();
        blink.update(List.of(walker), 0, null); List<Track> two = blink.update(List.of(walker), 250, null);
        check("clear person trusted on the second look", two.size() == 1 && two.get(0).confirmed);
        Detection faint = new Detection("person", .52f, .48f, .45f, .53f, .70f);
        Tracker unsure = new Tracker(); unsure.update(List.of(faint), 0, null);
        List<Track> faint2 = unsure.update(List.of(faint), 250, null);
        check("unsure person shown but not trusted yet", faint2.size() == 1 && !faint2.get(0).confirmed);
        check("unsure person trusted after a few looks", unsure.update(List.of(faint), 500, null).get(0).confirmed);
        blink.update(List.of(walker), 500, null); List<Track> held = blink.update(List.of(walker), 750, null);
        check("steady person shown", held.size() == 1 && held.get(0).confirmed);
        Detection odd = new Detection("chair", .8f, .4f, .5f, .5f, .7f); odd.doubtful = true;
        Tracker doubt = new Tracker(); List<Track> seenOdd = null;
        for (int i = 0; i < 8; i++) seenOdd = doubt.update(List.of(odd), i * 250L, null);
        check("doubtful chair is shown but never trusted", seenOdd.size() == 1 && !seenOdd.get(0).confirmed);
        Detection real = new Detection("chair", .8f, .4f, .5f, .5f, .7f);
        Tracker good = new Tracker(); List<Track> seenReal = null;
        for (int i = 0; i < 8; i++) seenReal = good.update(List.of(real), i * 250L, null);
        check("clear chair is trusted", seenReal.size() == 1 && seenReal.get(0).confirmed);
        int R = 0xFFFF2010, G = 0xFF20F0C0, Y = 0xFFFFC020;
        check("red lamp", SignalColor.classify(lamp(R, 6), 20, 50) == SignalColor.RED);
        check("green lamp", SignalColor.classify(lamp(G, 40), 20, 50) == SignalColor.GREEN);
        check("yellow lamp", SignalColor.classify(lamp(Y, 23), 20, 50) == SignalColor.YELLOW);
        check("dark housing", SignalColor.classify(lamp(0xFF202020, 6), 20, 50) == SignalColor.NONE);
        check("grey sky", SignalColor.classify(lamp(0xFFC8C8D0, 6), 20, 50) == SignalColor.NONE);
        {
            List<SignReader.Line> one = new ArrayList<>(); one.add(new SignReader.Line("STOP", .6f, .4f, .7f, .45f));
            check("stop sign text trusted on one read", new SignReader().read(one, 1000).size() == 1);
            Safety ssf = new Safety(); Safety.Input sin = new Safety.Input();
            sin.t = 5000; sin.speed = 9; sin.seeing = true; sin.tracks = new ArrayList<>(); sin.stopRead = true; sin.limit = Double.NaN;
            Safety.Event sev = ssf.update(sin);
            check("read stop sign warns", sev != null && sev.code.equals("stopsign"));
        }
        // fast lamp finder
        {
            int[] f = new int[W*H]; java.util.Arrays.fill(f, 0xFFB0B8C8);
            for (int r = 40; r < 80; r++) for (int c = 225; c < 245; c++) f[r*W+c] = 0xFF181818;
            for (int r = 46; r < 52; r++) for (int c = 232; c < 238; c++) f[r*W+c] = 0xFFFF2A20;
            LampFinder lf = new LampFinder();
            LampFinder.Lamp a1 = lf.find(f, W, H, .5f, .5f, null);
            check("lamp seen at once", a1 != null && a1.color == SignalColor.RED && !a1.confirmed);
            lf.find(f, W, H, .5f, .5f, null);
            check("lamp confirmed on third look", lf.find(f, W, H, .5f, .5f, null).confirmed);
            LampFinder inCar = new LampFinder(); List<float[]> cars = new ArrayList<>(); cars.add(new float[]{.4f,.1f,.6f,.45f});
            for (int i = 0; i < 4; i++) check("lamp inside a vehicle ignored " + i, inCar.find(f, W, H, .5f, .5f, cars) == null);
            int[] sky = new int[W*H]; java.util.Arrays.fill(sky, 0xFFB0B8C8);
            for (int r = 46; r < 52; r++) for (int c = 232; c < 238; c++) sky[r*W+c] = 0xFFFF2A20;
            check("lamp without a housing ignored", new LampFinder().find(sky, W, H, .5f, .5f, null) == null);
            int[] sign = new int[W*H]; java.util.Arrays.fill(sign, 0xFF181818);
            for (int r = 30; r < 90; r++) for (int c = 200; c < 290; c++) sign[r*W+c] = 0xFF10A040;
            check("big green sign ignored", new LampFinder().find(sign, W, H, .5f, .5f, null) == null);
            int[] low = f.clone();
            check("lamp below the horizon ignored", new LampFinder().find(low, W, H, .15f, .5f, null) == null);
            for (int r = 46; r < 52; r++) for (int c = 232; c < 238; c++) f[r*W+c] = 0xFF20E060;
            LampFinder sw = new LampFinder(); for (int i = 0; i < 3; i++) sw.find(f, W, H, .5f, .5f, null);
            check("green needs five looks", !sw.find(f, W, H, .5f, .5f, null).confirmed);
            check("green lamp read", sw.find(f, W, H, .5f, .5f, null).color == SignalColor.GREEN);
        }
        SignalState st = new SignalState();
        check("one read ignored", st.update(SignalColor.RED, 0) == SignalColor.NONE);
        check("two reads show", st.update(SignalColor.RED, 300) == SignalColor.RED);
        check("flicker held", st.update(SignalColor.NONE, 900) == SignalColor.RED);
        st.update(SignalColor.GREEN, 1000);
        check("changes to green", st.update(SignalColor.GREEN, 1300) == SignalColor.GREEN);
        check("expires", st.update(SignalColor.NONE, 3200) == SignalColor.NONE);
        double[][] cut = Geo.slice(new double[][]{{40,-75},{40.01,-75}}, 100, 200);
        check("slice", cut.length == 2 && Math.abs(Geo.distance(cut[0][0],cut[0][1],cut[1][0],cut[1][1]) - 100) < 1);
        check("tomtom limit", Math.abs(Geo.parseMaxSpeedKmh("35.00mph") - 56.33) < .1);
        check("mph", Math.abs(Geo.parseMaxSpeedKmh("55 mph") - 88.5) < .1 && Double.isNaN(Geo.parseMaxSpeedKmh("signals")));
        double[] p = Geo.project(new double[][]{{40,-75},{40.01,-75}}, 40.005, -75.0001);
        check("project", p[0] < 12 && Math.abs(p[1]-556) < 8);
        double[][] corner = {{40,-75},{40.0005,-75},{40.0005,-74.999}}; // 55 m north, then right (east)
        List<float[]> ahead = ArPath.build(corner, 0, ArPath.viewHeading(corner, 0, 0, Double.NaN), 120, 5);
        float[] near = ahead.get(4), far = ahead.get(ahead.size()-1);
        check("ar straight", Math.abs(near[0]) < .5 && Math.abs(near[1]-20) < .5);
        check("ar right turn " + far[0], far[0] > 30 && Math.abs(far[1]-55.6) < 1);
        double[][] leftward = {{40,-75},{40.0005,-75},{40.0005,-75.001}};
        List<float[]> lf = ArPath.build(leftward, 0, 0, 120, 5);
        check("ar left turn", lf.get(lf.size()-1)[0] < -30);
        double rd = ArPath.bearingAt(corner, 0);
        check("ar follows road", Math.abs(ArPath.viewHeading(corner, 0, 0, rd + 18) - rd) < .01);
        check("ar honours real turn-off", Math.abs(ArPath.turn(rd, ArPath.viewHeading(corner, 0, 0, rd + 40)) - 40) < .01);
        List<float[]> wild = new ArrayList<>(); wild.add(new float[]{0, 5, 0}); wild.add(new float[]{2, 15, 10}); wild.add(new float[]{40, 18, 50});
        check("ar stays in view", ArPath.inView(wild).size() == 2);
        LaneState kept = new LaneState(); kept.horizon = .5f; LaneDetector xd = new LaneDetector();
        for (int ms = 0; ms <= 3000; ms += 100) { road(); line(.18f, .5f, false, false); line(.82f, .5f, false, false); kept.update(xd.detect(g, y, W, H, .5f, .9f, .5f), ms, .5f, .9f); }
        check("good pair kept", kept.hasLeft && kept.hasRight);
        // the same highway false alarm seen on the road: a screen-sized "animal" and "person"
        check("highway glare animal rejected", !RoadUserFilter.plausible(new Detection("bear", .75f, .3f, .25f, .75f, .7f), .5f, 9f / 16f, true));
        // faded paint
        LaneDetector fd = new LaneDetector();
        road(); faint(.18f); faint(.82f);
        LaneDetector.Result fr = fd.detect(g, y, W, H, .5f, .9f, .5f);
        check("faded lines", fr.left != null && fr.right != null && Math.abs(fr.left.x(.9f) - .18f) < .04);
        LaneState ls = new LaneState();
        LaneDetector gd = new LaneDetector();
        for (int ms = 0; ms <= 3000; ms += 100) { road(); line(.18f, .5f, false, false); line(.82f, .5f, false, false); ls.update(gd.detect(g, y, W, H, .5f, .9f, .5f), ms, .5f, .9f); }
        for (int ms = 3100; ms <= 6000; ms += 100) { road(); line(.18f, .5f, false, false); ls.update(gd.detect(g, y, W, H, .5f, .9f, .5f), ms, .5f, .9f); }
        check("missing side estimated", ls.hasRight && ls.estimatedRight && Math.abs(ls.ra + ls.rb * .9f - .82f) < .05);

        // neighbour drifting into our lane
        Predictor pr = new Predictor(); Safety.Event pe = null; String intent = "";
        for (int ms = 0; ms <= 2500; ms += 100) {
            Track c = car(1, 25, 3.5f - ms / 1000f, 0);
            Safety.Event x = pr.update(ms, 20, List.of(c)); if (x != null) pe = x; if (!c.intent.isEmpty()) intent = c.intent;
        }
        check("cut-in predicted " + intent, pe != null && pe.code.equals("p-cut"));
        pr = new Predictor(); pe = null;
        for (int ms = 0; ms <= 4000; ms += 100) { Safety.Event x = pr.update(ms, 20, List.of(car(2, 25, 3.5f, 0))); if (x != null) pe = x; }
        check("steady neighbour quiet", pe == null);
        pr = new Predictor(); pe = null;
        for (int ms = 0; ms <= 3000; ms += 100) { Track c = car(3, 30, 0, -3f * ms / 1000f); c.lead = true; Safety.Event x = pr.update(ms, 20, List.of(c)); if (x != null) pe = x; }
        check("slowing predicted", pe != null && pe.code.equals("p-slow"));
        pr = new Predictor(); pe = null;
        for (int ms = 0; ms <= 9000; ms += 100) { Safety.Event x = pr.update(ms, 20, List.of(car(4, 30, (float) Math.sin(ms / 600.0), 0))); if (x != null) pe = x; }
        check("swerving neighbour no longer nags", pe == null || !pe.code.equals("p-weave"));
        pr = new Predictor(); pe = null;
        for (int ms = 0; ms <= 3000; ms += 100) { Safety.Event x = pr.update(ms, 20, List.of(car(5, 25, 3.5f - ms / 1000f, 0), car(6, 25, -2f - ms / 1000f, 0))); if (x != null) pe = x; }
        check("own turn ignored", pe == null);
        check("weather kinds", Conditions.kind(0) == Conditions.CLEAR && Conditions.kind(63) == Conditions.RAIN && Conditions.kind(73) == Conditions.SNOW
                && Conditions.kind(66) == Conditions.ICE && Conditions.kind(45) == Conditions.FOG && Double.isNaN(Conditions.suggested(25, Conditions.CLEAR)));
        // closing gently: quiet when dry, warns earlier in snow
        Safety.Event dry = null, snowy = null;
        for (double caution : new double[]{1, 1.5}) {
            Safety sf = new Safety(); Safety.Event got = null; Track c = car(9, 38, 0, -10); c.lead = true;
            for (int ms = 0; ms <= 600; ms += 100) { Safety.Input si = new Safety.Input(); si.t = ms; si.speed = 20; si.seeing = true; si.tracks = List.of(c); si.caution = caution; got = sf.update(si); }
            if (caution == 1) dry = got; else snowy = got;
        }
        check("earlier warning in snow", dry == null && snowy != null);
        ViewQuality vq = new ViewQuality(); int[] fog = new int[W*H]; java.util.Arrays.fill(fog, 150); boolean blind = false;
        for (int ms = 0; ms <= 8000; ms += 200) blind = vq.update(fog, W, H, 150, .9f, ms);
        check("blocked view", blind);
        int[] busy = new int[W*H]; for (int i = 0; i < busy.length; i++) busy[i] = (i % W / 6) % 2 == 0 ? 60 : 180;
        for (int ms = 8200; ms <= 12000; ms += 200) blind = vq.update(busy, W, H, 120, .9f, ms);
        check("view recovers", !blind);
        // camera model: a car x metres right of us, z ahead, as the detector would box it, side included
        // parked car beside the road while we drive at 12 m/s: parked, never the lead, no brake warning
        Tracker tp = new Tracker(); tp.ego = 12; Safety sp = new Safety(); Safety.Event pev = null; Track pk = null;
        for (int ms = 0; ms <= 2600; ms += 130) {
            List<Track> o = tp.update(List.of(seen(3.0f, 40 - 12 * ms / 1000f)), ms, null);
            pk = o.isEmpty() ? null : o.get(0);
            Safety.Input si = new Safety.Input(); si.t = ms; si.speed = 12; si.seeing = true; si.tracks = o; Safety.Event x = sp.update(si); if (x != null) pev = x;
        }
        check("parked quiet", pk != null && pk.motion == Track.PARKED && !pk.lead && !pk.inPath && pev == null);
        Tracker tm = new Tracker(); tm.ego = 12; Track mv = null;
        for (int ms = 0; ms <= 2000; ms += 130) { List<Track> o = tm.update(List.of(seen(0.1f, 20)), ms, null); mv = o.isEmpty() ? null : o.get(0); }
        check("moving car", mv != null && mv.motion == Track.MOVING && mv.lead && mv.inPath);
        Tracker tn = new Tracker(); tn.ego = 12; Track nx = null;
        for (int ms = 0; ms <= 2000; ms += 130) { List<Track> o = tn.update(List.of(seen(3.6f, 14)), ms, null); nx = o.isEmpty() ? null : o.get(0); }
        check("next lane car is not ours", nx != null && !nx.lead && !nx.inPath && Math.abs(nx.lateral - 3.6f) < 0.8f);
        Tracker ts = new Tracker(); ts.ego = 12; sp = new Safety(); pev = null; Track stc = null;
        for (int ms = 0; ms <= 2600; ms += 130) {
            List<Track> o = ts.update(List.of(seen(0.2f, 45 - 12 * ms / 1000f)), ms, null); stc = o.isEmpty() ? null : o.get(0);
            Safety.Input si = new Safety.Input(); si.t = ms; si.speed = 12; si.seeing = true; si.tracks = o; Safety.Event x = sp.update(si); if (x != null && x.code.equals("brake")) pev = x;
        }
        check("stopped car dead ahead still warns", pev != null && stc.motion == Track.STOPPED && stc.lead);
        Tracker tc = new Tracker(); tc.ego = 15; tc.curvature = 1 / 150.0; List<Track> bend = null;
        for (int ms = 0; ms <= 1500; ms += 130) bend = tc.update(List.of(seen(-3f, 30), seen(0.5f, 30)), ms, null);
        Track onBend = bend.get(0).lateral < 0 ? bend.get(0) : bend.get(1), straight = onBend == bend.get(0) ? bend.get(1) : bend.get(0);
        check("path follows the bend", onBend.inPath && onBend.lead && !straight.inPath);
        Tracker tg = new Tracker(); tg.ego = 0; Track go = null;
        for (int ms = 0; ms <= 2000; ms += 130) { List<Track> o = tg.update(List.of(seen(0f, 8 + 4 * ms / 1000f)), ms, null); go = o.isEmpty() ? null : o.get(0); }
        check("car pulling away while we wait", go != null && go.motion == Track.MOVING);
        Track side = new Track(); side.hits = 5; side.id = 1; side.label = "traffic light"; side.left = .8f; side.right = .84f; side.top = .2f; side.bottom = .3f;
        Track mid = new Track(); mid.hits = 5; mid.id = 2; mid.label = "traffic light"; mid.left = .52f; mid.right = .54f; mid.top = .2f; mid.bottom = .28f;
        check("our light only", new SignalPicker().pick(List.of(side, mid), .5f, .5f, 1920) == mid && !side.ours);
        SignReader sr = new SignReader();
        List<SignReader.Line> sign = List.of(new SignReader.Line("SPEED", 10, 10, 60, 22), new SignReader.Line("LIMIT", 12, 24, 58, 36), new SignReader.Line("15", 20, 40, 50, 66));
        check("one read waits", sr.read(sign, 1000).isEmpty());
        List<SignReader.Sign> got = sr.read(sign, 1700);
        check("limit sign", got.size() == 1 && got.get(0).limit == 15);
        SignReader sr2 = new SignReader(); List<SignReader.Line> st2 = List.of(new SignReader.Line("STOP", 0, 0, 40, 20), new SignReader.Line("Bus Stop Cafe", 0, 80, 90, 95));
        sr2.read(st2, 1000); got = sr2.read(st2, 1500);
        check("stop word", got.size() == 1 && got.get(0).code.equals("stop"));
        check("road check never slowed when moving or warm", Pace.detectMs(0, 28, 0) <= 100 && Pace.detectMs(2, 12, 0) <= 100);
        check("rests when parked", Pace.detectMs(0, 0, 10_000) == 300 && Pace.detectMs(0, 0, 200_000) == 600);
        check("backs off only when hot", Pace.detectMs(3, 28, 0) == 160 && Pace.detectMs(4, 28, 0) == 260 && Pace.frameMs(3) > Pace.frameMs(0));
        int farN = 0, farSlow = 0; for (int i = 0; i < 6; i++) { if (Pace.pass(i, 28) == 4) farN++; if (Pace.pass(i, 12) == 4) farSlow++; }
        check("far road at highway speed", farN == 2 && farSlow == 0);
        check("sign reading gives way first", Pace.signMs(2, 28) > Pace.signMs(0, 28) && Pace.signMs(0, 28) <= 1200 && Pace.signMs(3, 12) >= 1500);
        // two red lamps level with each other, a little below the horizon: one car; a red wash: nothing
        int TW = 480, TH = 270; int[] dark = new int[TW * TH];
        for (int y = 150; y < 155; y++) { for (int x = 220; x < 226; x++) dark[y * TW + x] = 0xFFE02020; for (int x = 262; x < 268; x++) dark[y * TW + x] = 0xFFE02020; }
        List<Detection> lamps = Taillights.find(dark, TW, TH, .5f, .85f, TH / (float) TW);
        check("tail lamps make a car", lamps.size() == 1 && lamps.get(0).lamps && lamps.get(0).left < 220 / 480f && lamps.get(0).right > 268 / 480f);
        int[] wash = new int[TW * TH]; java.util.Arrays.fill(wash, 0xFFD01818);
        check("red wash is not a car", Taillights.find(wash, TW, TH, .5f, .85f, TH / (float) TW).isEmpty());
        int[] sky = new int[TW * TH];
        for (int y = 60; y < 65; y++) { for (int x = 220; x < 226; x++) sky[y * TW + x] = 0xFFE02020; for (int x = 262; x < 268; x++) sky[y * TW + x] = 0xFFE02020; }
        check("red lights in the sky are not a car", Taillights.find(sky, TW, TH, .5f, .85f, TH / (float) TW).isEmpty());
        Scene sc = new Scene(); Track a1 = car(40, 30, 1, 0), noRange = car(41, Float.NaN, 0, 0), nearer = car(42, 12, -3, 0);
        sc.feed(List.of(a1, noRange, nearer), 1000); List<Scene.Thing> th = sc.step(1000);
        check("3d places only measured things, farN first", th.size() == 2 && th.get(0).id == 40);
        a1.distance = 20; sc.feed(List.of(a1), 1200); th = sc.step(1200);
        check("3d glides", th.get(0).z < 30 && th.get(0).z > 20);
        for (int ms = 1400; ms <= 3000; ms += 100) th = sc.step(ms);
        check("3d drops lost things", th.isEmpty());
        Track ghost = car(43, 15, 0, 0); ghost.label = "person"; sc.feed(List.of(ghost), 3100);
        check("3d hides unproven people", sc.step(3100).isEmpty());
        float[] nearP = Scene.project(2, 5, 0, 1000, 600), away = Scene.project(2, 50, 0, 1000, 600);
        check("3d perspective", nearP[0] > away[0] && nearP[1] > away[1] && away[0] > 500 && nearP[1] < 600);
        LaneState laneX = new LaneState(); laneX.hasLeft = laneX.hasRight = true; laneX.la = 1.1f; laneX.lb = -1f; laneX.ra = -.1f; laneX.rb = 1f;
        float top = laneX.drawTop(.55f);
        check("lanes stop below where they meet", top > .6f && laneX.ra + laneX.rb * top > laneX.la + laneX.lb * top);
        Tracker trkX = new Tracker(); List<Detection> d1 = List.of(new Detection("car", .6f, .50f, .50f, .53f, .53f));
        trkX.update(d1, 0, null); List<Track> tr1 = trkX.update(List.of(new Detection("car", .6f, .525f, .50f, .555f, .53f)), 200, null);
        check("small farN car followed", tr1.size() == 1 && tr1.get(0).hits == 2);
        Advisor.Input pv = new Advisor.Input(); pv.speed = 28; pv.poorView = true;
        check("no all clear when blind", Advisor.advise(pv).text.startsWith("Low camera"));
        check("health ok when driving on pace", Load.health(120, 90, 100, true) == Load.OK);
        check("health slipping", Load.health(250, 90, 100, true) == Load.SLIPPING);
        check("health behind", Load.health(450, 90, 100, true) == Load.BEHIND);
        check("health stalled check is behind", Load.health(100, 90, 900, true) == Load.BEHIND);
        check("parked is never judged", Load.health(900, 300, 5000, false) == Load.OK);
        Load ld = new Load();
        check("a short stumble keeps the extras", !ld.update(0, Load.BEHIND) && !ld.update(2000, Load.BEHIND) && !ld.update(2500, Load.OK));
        ld = new Load(); ld.update(0, Load.BEHIND);
        check("far behind 3 s pauses extras", ld.update(3000, Load.BEHIND) && ld.paused());
        check("slipping does not bring them back", ld.update(4000, Load.SLIPPING) && ld.update(20000, Load.SLIPPING));
        ld.update(21000, Load.OK);
        check("not back until healthy a good while", ld.update(25000, Load.OK) && !ld.update(29000, Load.OK));
        {
            // 20x50 standing light, lamp rows: top 3..8, middle 22..27, bottom 40..45
            int orange = 0xFFFFA020, lime = 0xFFB0F030, amber = 0xFFFFB000;
            check("orange lamp at the top is red", SignalColor.classify(lamp(orange, 3), 20, 50) == SignalColor.RED);
            check("amber lamp in the middle stays yellow", SignalColor.classify(lamp(amber, 22), 20, 50) == SignalColor.YELLOW);
            check("lime lamp at the bottom is green", SignalColor.classify(lamp(lime, 40), 20, 50) == SignalColor.GREEN);
            check("yellowish lamp at the bottom is green", SignalColor.classify(lamp(0xFFD8F040, 40), 20, 50) == SignalColor.GREEN);
            SignalState sa = new SignalState();
            int Rr = SignalColor.RED, Yy = SignalColor.YELLOW, Gg = SignalColor.GREEN;
            sa.update(Gg, 0); sa.update(Gg, 100); sa.update(Yy, 2000); int y1 = sa.update(Yy, 2100);
            check("green then yellow shows yellow", y1 == Yy);
            long tt = 2100; int last = y1;
            for (int i = 0; i < 80; i++) { tt += 100; last = sa.update(Yy, tt); }
            check("yellow that will not end becomes red", last == Rr);
            SignalState sb = new SignalState();
            sb.update(Rr, 0); sb.update(Rr, 100); sb.update(Yy, 1000);
            check("yellow right after red is red", sb.update(Yy, 1100) == Rr);
            sb.update(Gg, 5000); sb.update(Gg, 5100);
            sb.update(Yy, 9000);
            check("red, green, then yellow is a real yellow", sb.update(Yy, 9100) == Yy);
            SignalState sfirst = new SignalState();
            sfirst.update(Yy, 0);
            check("first sight of yellow shows yellow for now", sfirst.update(Yy, 100) == Yy);
        }
        {
            int whole = 0, wholeNear = 0;
            for (int i = 0; i < 6; i++) { if (Pace.pass(i, 10) == 0) whole++; if (Pace.pass(i, 10, true) == 0) wholeNear++; }
            check("whole picture once in six normally", whole == 1);
            check("whole picture every other look with a car close ahead", wholeNear == 3);
            check("near pass still visits the zoomed looks", Pace.pass(1, 10, true) == 1 && Pace.pass(3, 10, true) == 2 && Pace.pass(5, 10, true) == 3);
            Detection bigCar = new Detection("car", .8f, .30f, .35f, .70f, .75f);
            Detection smallCar = new Detection("car", .8f, .45f, .45f, .55f, .55f);
            Tracker tnear = new Tracker(), tfar = new Tracker();
            tnear.update(List.of(bigCar), 0, null); tnear.update(List.of(bigCar), 300, null);
            tfar.update(List.of(smallCar), 0, null); tfar.update(List.of(smallCar), 300, null);
            check("close car kept through a missed look", tnear.update(new ArrayList<Detection>(), 2000, null).size() == 1);
            check("far car dropped after 1.2 s", tfar.update(new ArrayList<Detection>(), 2000, null).isEmpty());
            check("close car dropped in the end", tnear.update(new ArrayList<Detection>(), 3500, null).isEmpty());
        }
        {
            // a typical phone: main 6.3 mm lens on a 9.8 x 7.3 mm sensor, telephoto 15 mm on 4.9 x 3.7 mm, wide 2.2 mm on 6.4 x 4.8 mm
            double mainEq = Lens.equivalent(6.3, 9.8, 7.3), teleEq = Lens.equivalent(15.0, 4.9, 3.7), wideEq = Lens.equivalent(2.2, 6.4, 4.8);
            check("main lens about a 24 mm view", mainEq > 20 && mainEq < 30);
            check("3x telephoto is told apart from the main lens", Lens.isTele(Lens.zoomOver(teleEq, mainEq)));
            check("ultrawide is told apart from the main lens", Lens.isUltraWide(Lens.zoomOver(wideEq, mainEq)));
            check("main lens is neither tele nor ultrawide", !Lens.isTele(1.0) && !Lens.isUltraWide(1.0));
            check("unknown lens data gives no zoom", Lens.zoomOver(0, mainEq) == 0 && Lens.equivalent(0, 9.8, 7.3) == 0);
        }
        {
            java.util.function.BiFunction<Float, Float, Track> pkCar = (pd, plat) -> {
                Track k = new Track(); k.label = "car"; k.hits = 10; k.distance = pd; k.lateral = plat; k.motion = Track.PARKED; k.lastSeen = 1000; return k; };
            List<Track> pkRow = List.of(pkCar.apply(8f, 3f), pkCar.apply(21f, 3.1f));
            ParkingSpots.Spot pkSpot = ParkingSpots.find(pkRow, 1000);
            check("gap between two pkCar cars on the right is a space", pkSpot != null && pkSpot.right && pkSpot.length > 7.5 && pkSpot.length < 8.6);
            check("space starts after the near car", pkSpot != null && Math.abs(pkSpot.ahead - 12.6f) < 0.1f);
            check("cars bumper to bumper leave no space", ParkingSpots.find(List.of(pkCar.apply(8f, 3f), pkCar.apply(13f, 3f)), 1000) == null);
            check("a long empty stretch is not called a space", ParkingSpots.find(List.of(pkCar.apply(6f, 3f), pkCar.apply(26f, 3f)), 1000) == null);
            check("cars on different kerb lines make no space", ParkingSpots.find(List.of(pkCar.apply(8f, 3f), pkCar.apply(21f, 4.9f)), 1000) == null);
            check("a space on the left is found on the left", ParkingSpots.find(List.of(pkCar.apply(8f, -3f), pkCar.apply(21f, -3f)), 1000).right == false);
            Track pkMoving = pkCar.apply(21f, 3f); pkMoving.motion = Track.MOVING;
            check("a pkMoving car is not a pkCar one", ParkingSpots.find(List.of(pkCar.apply(8f, 3f), pkMoving), 1000) == null);
            ParkingSpots pkNow = new ParkingSpots();
            check("one look is not enough", pkNow.update(pkRow, 1000, 4) == null);
            pkNow.update(pkRow, 1300, 4);
            check("three looks in a pkRow show the space", pkNow.update(pkRow, 1600, 4) != null);
            check("space is held for a moment", pkNow.update(new ArrayList<Track>(), 2600, 4) != null);
            check("space is gone after the hold", pkNow.update(new ArrayList<Track>(), 5000, 4) == null);
            check("nothing said at road speed", new ParkingSpots().update(pkRow, 1000, 20) == null);
        }
        {
            int[] fcDark = new int[400]; java.util.Arrays.fill(fcDark, 0xFF101010);
            int[] fcGlare = new int[400]; java.util.Arrays.fill(fcGlare, 0xFF202020); for (int i = 0; i < 120; i++) fcGlare[i] = 0xFFFFFFFF;
            int[] fcLamp = new int[400]; java.util.Arrays.fill(fcLamp, 0xFF101010); for (int i = 0; i < 20; i++) fcLamp[i] = 0xFF40FFC0;
            int[] fcFace = new int[400]; java.util.Arrays.fill(fcFace, 0xFF301010); for (int i = 0; i < 160; i++) fcFace[i] = 0xFFC02020;
            check("empty darkness is not shown as a light", !FocusCheck.worthShowing(false, fcDark));
            check("a lit fcLamp is shown", FocusCheck.worthShowing(false, fcLamp));
            check("white fcGlare is not a stop sign", !FocusCheck.worthShowing(true, fcGlare));
            check("fcDark box is not a stop sign", !FocusCheck.worthShowing(true, fcDark));
            check("a red fcFace is a stop sign", FocusCheck.worthShowing(true, fcFace));
            LimitGate fcGate = new LimitGate();
            double fcMap = 11.2;   // 25 mph
            check("a sign near the fcMap limit is believed at once", fcGate.accept(15.6, fcMap, 1000));
            check("a far-off sign is not believed on one read", !fcGate.accept(24.6, fcMap, 2000));
            check("the same far-off value read again is believed", fcGate.accept(24.6, fcMap, 9000));
            check("with no fcMap limit the sign is believed", new LimitGate().accept(24.6, Double.NaN, 1000));
            LimitGate fcLate = new LimitGate(); fcLate.accept(24.6, fcMap, 1000);
            check("a second read too fcLate starts over", !fcLate.accept(24.6, fcMap, 40000));
        }
        {
            // yellow turns red only while we are stopped or crawling
            SignalState ssA = new SignalState();
            for (int i = 0; i < 4; i++) ssA.update(SignalColor.RED, 1000 + i * 100, 0);
            int ssGot = 0;
            for (int i = 0; i < 4; i++) ssGot = ssA.update(SignalColor.YELLOW, 2000 + i * 100, 0);
            check("yellow right after red, stopped, is red", ssGot == SignalColor.RED);
            SignalState ssB = new SignalState();
            for (int i = 0; i < 4; i++) ssB.update(SignalColor.RED, 1000 + i * 100, 12);
            for (int i = 0; i < 4; i++) ssGot = ssB.update(SignalColor.YELLOW, 2000 + i * 100, 12);
            check("yellow after red at speed stays yellow", ssGot == SignalColor.YELLOW);
            SignalState ssC = new SignalState();
            for (int i = 0; i < 80; i++) ssGot = ssC.update(SignalColor.YELLOW, 1000 + i * 100, 15);
            check("a long yellow at speed is not made red", ssGot == SignalColor.YELLOW);
            SignalState ssD = new SignalState();
            for (int i = 0; i < 80; i++) ssGot = ssD.update(SignalColor.YELLOW, 1000 + i * 100, 0);
            check("a long yellow while stopped is red", ssGot == SignalColor.RED);
            // a single red lamp is found; a crowd of red dots (a speed board) is not
            int lw = 160, lh = 90;
            int[] lampPx = new int[lw * lh]; java.util.Arrays.fill(lampPx, 0xFF101010);
            for (int y = 20; y < 23; y++) for (int x = 80; x < 83; x++) lampPx[y * lw + x] = 0xFFFF2020;
            LampFinder lf1 = new LampFinder();
            LampFinder.Lamp lampGot = null;
            for (int i = 0; i < 4; i++) lampGot = lf1.find(lampPx, lw, lh, 0.6f, 0.5f, new ArrayList<float[]>());
            check("a single red lamp is found", lampGot != null && lampGot.confirmed && lampGot.color == SignalColor.RED);
            int[] boardPx = new int[lw * lh]; java.util.Arrays.fill(boardPx, 0xFF101010);
            for (int gy = 0; gy < 4; gy++) for (int gx = 0; gx < 6; gx++)
                for (int y = 0; y < 2; y++) for (int x = 0; x < 2; x++) boardPx[(18 + gy * 5 + y) * lw + 62 + gx * 5 + x] = 0xFFFF2020;
            LampFinder lf2 = new LampFinder();
            LampFinder.Lamp boardGot = null;
            for (int i = 0; i < 6; i++) boardGot = lf2.find(boardPx, lw, lh, 0.6f, 0.5f, new ArrayList<float[]>());
            check("a crowd of red dots is not a traffic light", boardGot == null || !boardGot.confirmed);
        }
        {
            // lights that cannot be ours
            Track sgNear = new Track(); sgNear.id = 11; sgNear.label = "traffic light"; sgNear.hits = 6;
            sgNear.left = .50f; sgNear.right = .52f; sgNear.top = .20f; sgNear.bottom = .27f;
            check("steady central light is plausible", SignalPicker.plausible(sgNear, List.of(sgNear), .5f, .5f, 1920));
            Track sgAcross = new Track(); sgAcross.id = 12; sgAcross.label = "traffic light"; sgAcross.hits = 6;
            sgAcross.left = .70f; sgAcross.right = .715f; sgAcross.top = .20f; sgAcross.bottom = .26f;
            check("a light far across the road is not ours", !SignalPicker.plausible(sgAcross, List.of(sgAcross), .5f, .5f, 1920));
            Track sgNew = new Track(); sgNew.id = 13; sgNew.label = "traffic light"; sgNew.hits = 1;
            sgNew.left = .50f; sgNew.right = .52f; sgNew.top = .20f; sgNew.bottom = .27f;
            check("a light seen once is not trusted", !SignalPicker.plausible(sgNew, List.of(sgNew), .5f, .5f, 1920));
            Track sgLow = new Track(); sgLow.id = 14; sgLow.label = "traffic light"; sgLow.hits = 6;
            sgLow.left = .50f; sgLow.right = .52f; sgLow.top = .48f; sgLow.bottom = .52f;
            check("a red lamp at the horizon is not a signal", !SignalPicker.plausible(sgLow, List.of(sgLow), .5f, .5f, 1920));
            Track sgCar = new Track(); sgCar.id = 15; sgCar.label = "car"; sgCar.hits = 6;
            sgCar.left = .44f; sgCar.right = .60f; sgCar.top = .33f; sgCar.bottom = .44f;
            Track sgTail = new Track(); sgTail.id = 16; sgTail.label = "traffic light"; sgTail.hits = 6;
            sgTail.left = .45f; sgTail.right = .47f; sgTail.top = .32f; sgTail.bottom = .36f;
            check("a lamp on a car is not a signal", !SignalPicker.plausible(sgTail, List.of(sgTail, sgCar), .5f, .5f, 1920));
            // a lamp pair the width of a car is tail lights; one lamp alone is a signal
            int lw2 = 160, lh2 = 90;
            int[] twin = new int[lw2 * lh2]; java.util.Arrays.fill(twin, 0xFF101010);
            for (int y = 20; y < 23; y++) for (int x = 70; x < 73; x++) twin[y * lw2 + x] = 0xFFFF2020;
            for (int y = 20; y < 23; y++) for (int x = 88; x < 91; x++) twin[y * lw2 + x] = 0xFFFF2020;
            LampFinder lfT = new LampFinder(); LampFinder.Lamp twinGot = null;
            for (int i = 0; i < 5; i++) twinGot = lfT.find(twin, lw2, lh2, 0.6f, 0.5f, new ArrayList<float[]>());
            check("a level pair of red lamps is a car, not a signal", twinGot == null || !twinGot.confirmed);
            int[] sgFar = new int[lw2 * lh2]; java.util.Arrays.fill(sgFar, 0xFF101010);
            for (int y = 20; y < 23; y++) for (int x = 124; x < 127; x++) sgFar[y * lw2 + x] = 0xFFFF2020;
            LampFinder lfF = new LampFinder(); LampFinder.Lamp farGot = null;
            for (int i = 0; i < 5; i++) farGot = lfF.find(sgFar, lw2, lh2, 0.6f, 0.5f, new ArrayList<float[]>());
            check("a lamp far off to the side is not ours", farGot == null || !farGot.confirmed);
            // a lamp just outside a car's box is still the car's
            int[] nearCar = new int[lw2 * lh2]; java.util.Arrays.fill(nearCar, 0xFF101010);
            for (int y = 30; y < 33; y++) for (int x = 85; x < 88; x++) nearCar[y * lw2 + x] = 0xFFFF2020;
            List<float[]> boxes = new ArrayList<>(); boxes.add(new float[]{0.55f, 0.34f, 0.75f, 0.55f});
            LampFinder lfN = new LampFinder(); LampFinder.Lamp nearGot = null;
            for (int i = 0; i < 5; i++) nearGot = lfN.find(nearCar, lw2, lh2, 0.6f, 0.5f, boxes);
            check("a lamp beside a car's box is the car's", nearGot == null || !nearGot.confirmed);
        }
        {
            // risk level: up at once, down only after a quiet hold
            Risk rk = new Risk();
            check("risk starts normal", rk.update(0, 0) == Risk.NORMAL);
            check("risk rises at once", rk.update(100, Risk.CRITICAL) == Risk.CRITICAL);
            check("risk holds after the danger passes", rk.update(1000, 0) == Risk.CRITICAL);
            check("risk steps down after the hold", rk.update(5000, 0) < Risk.CRITICAL);
            check("risk reaches normal in the end", rk.update(30000, 0) == Risk.NORMAL || rk.update(60000, 0) == Risk.NORMAL);
            check("advice maps to risk", Risk.fromAdvice(Advisor.DANGER) == Risk.CRITICAL && Risk.fromAdvice(Advisor.WARN) == Risk.WARNING
                    && Risk.fromAdvice(Advisor.INFO) == Risk.ADVISORY && Risk.fromAdvice(Advisor.GOOD) == Risk.NORMAL);

            // shockwave: two cars ahead both losing speed
            Shockwave sw = new Shockwave(); Safety.Event swGot = null;
            for (int i = 0; i < 30; i++) {
                float other = 25f - i * 0.2f; // 25 down to 19.2 m/s over three seconds
                Track ta = car(1, 40, 0, other - 25f), tb = car(2, 60, 0.5f, other - 25f);
                ta.hits = tb.hits = 10;
                Safety.Event e = sw.update(i * 100L, 25, List.of(ta, tb));
                if (e != null) swGot = e;
            }
            check("two cars slowing ahead is a slowdown", swGot != null && swGot.code.equals("shock"));
            Shockwave sw1 = new Shockwave(); Safety.Event one = null;
            for (int i = 0; i < 30; i++) {
                Track ta = car(1, 40, 0, -(i * 0.2f)); ta.hits = 10;
                Track tb = car(2, 60, 0.5f, 0f); tb.hits = 10;
                Safety.Event e = sw1.update(i * 100L, 25, List.of(ta, tb));
                if (e != null) one = e;
            }
            check("one slowing car is left to the car-ahead warnings", one == null);
            Shockwave swSteady = new Shockwave(); Safety.Event steady = null;
            for (int i = 0; i < 30; i++) {
                Track ta = car(1, 40, 0, -3f); ta.hits = 10; Track tb = car(2, 60, 0.5f, -3f); tb.hits = 10;
                Safety.Event e = swSteady.update(i * 100L, 25, List.of(ta, tb));
                if (e != null) steady = e;
            }
            check("slower but steady cars are not a slowdown", steady == null);

            // lane health: missing lanes are said, once, after a few seconds
            LaneHealth lh = new LaneHealth(); boolean said = false, early = false;
            for (int i = 0; i < 80; i++) {
                boolean laneSaid = lh.update(i * 100L, true, false);
                if (laneSaid) { said = true; if (i < 45) early = true; }
            }
            check("lane loss is announced once after a wait", said && !early && lh.unavailable);
            for (int i = 80; i < 110; i++) lh.update(i * 100L, true, true);
            check("lanes are back after steady lines", !lh.unavailable);
            LaneHealth lhOff = new LaneHealth();
            for (int i = 0; i < 100; i++) lhOff.update(i * 100L, false, false);
            check("nothing said when lane assist is not wanted", !lhOff.unavailable);

            // path guess: a car sliding towards our lane is flagged, a steady one is not
            PathGuess pg = new PathGuess();
            for (int i = 0; i < 20; i++) {
                Track ta = car(1, 30, 4.5f - i * 0.1f, 0f); ta.inPath = false; ta.id = 1;
                Track tb = car(2, 35, -3.5f, 0f);
                pg.update(i * 100L, 20, List.of(ta, tb));
            }
            PathGuess.Guess ga = pg.get(1), gb = pg.get(2);
            check("a car drifting in is flagged", ga != null && ga.worrying && ga.at[2][0] < ga.at[0][0]);
            check("a steady car is not flagged", gb != null && !gb.worrying && Math.abs(gb.side) < 0.2f);
            check("the margin grows with time", ga != null && ga.at[2][2] > ga.at[0][2]);

            // event log round trip, odd characters cannot break a line
            EventLog.Entry le = new EventLog.Entry();
            le.time = 1700000000000L; le.lat = 40.0123; le.lon = -75.7; le.speed = 13.4; le.code = "brake"; le.text = "BRAKE\tNOW\nnow";
            le.risk = "CRITICAL"; le.ttc = 1.8; le.distance = 22; le.confidence = 0.83; le.clip = "LOCK_DASH_1";
            EventLog.Entry back = EventLog.parseLine(EventLog.line(le));
            check("event line survives a round trip", back != null && back.time == le.time && back.code.equals("brake")
                    && Math.abs(back.lat - 40.0123) < 1e-5 && Math.abs(back.ttc - 1.8) < 1e-5 && back.clip.equals("LOCK_DASH_1") && !back.text.contains("\n"));
            EventLog.Entry blank = new EventLog.Entry(); blank.time = 5; blank.code = "x";
            EventLog.Entry b2 = EventLog.parseLine(EventLog.line(blank));
            check("unknown place and ttc stay unknown", b2 != null && Double.isNaN(b2.lat) && Double.isNaN(b2.ttc));
            check("a broken line is skipped", EventLog.parseLine("junk") == null);
            String logText = EventLog.line(le) + "\n" + EventLog.line(blank) + "\nbad\n";
            List<EventLog.Entry> logGot = EventLog.parse(logText, 10);
            check("newest event comes first", logGot.size() == 2 && logGot.get(0).time == 5);
            check("a plain speed reminder keeps no clip", !EventLog.keepsClip("limit", Advisor.INFO) && !EventLog.keepsClip("red", Advisor.WARN));
            check("a hard hazard keeps its clip", EventLog.keepsClip("brake", Advisor.DANGER) && EventLog.keepsClip("p-cut", Advisor.WARN));
        }
        {   // glasses HUD: short lines, nothing when calm, danger at once, no flicker
            HudPicker hp = new HudPicker();
            HudPicker.Input h = new HudPicker.Input();
            h.t = 0; h.speed = 25; h.level = Advisor.GOOD; h.text = "No hazard detected. Drive smoothly.";
            check("calm drive sends nothing", hp.update(h) == HudPicker.KEEP && hp.line().isEmpty());
            h.t = 1000; h.level = Advisor.WARN; h.text = "Over the speed limit"; h.limit = 65 / 2.23694; h.speed = 72 / 2.23694;
            check("over the limit shows speed and limit", hp.update(h) == HudPicker.POST && hp.line().equals("! OVER LIMIT 72 / 65"));
            h.t = 1500; h.speed = 73 / 2.23694;
            check("new numbers wait before resending", hp.update(h) == HudPicker.KEEP);
            h.t = 1600; h.alarm = "BRAKE"; h.level = Advisor.DANGER; h.text = "BRAKE NOW";
            check("brake goes out at once", hp.update(h) == HudPicker.POST && hp.line().equals("!! BRAKE !!"));
            h.t = 1700; h.alarm = null; h.level = Advisor.WARN; h.text = "Drifting out of lane";
            check("a smaller warning waits while brake is up", hp.update(h) == HudPicker.KEEP && hp.line().startsWith("!!"));
            h.t = 6000;
            check("then it shows", hp.update(h) == HudPicker.POST && hp.line().equals("! LANE DRIFT"));
            h.level = Advisor.GOOD; h.text = "No hazard detected. Drive smoothly."; h.t = 7000;
            check("line holds a moment after calm", hp.update(h) == HudPicker.KEEP);
            h.t = 11000;
            check("then it clears", hp.update(h) == HudPicker.CLEAR && hp.line().isEmpty());
            h.t = 12000; h.turnDir = -1; h.turnMeters = 152;
            check("near turn shows in feet", hp.update(h) == HudPicker.POST && hp.line().equals("<< LEFT in 500 ft"));
            h.turns = false; h.t = 20000;
            check("turns can be left to the glasses' own navigation", hp.update(h) != HudPicker.POST);
            h.turns = true; h.light = SignalColor.RED; h.t = 30000;
            check("red light while moving", hp.update(h) == HudPicker.POST && hp.line().equals("! RED LIGHT"));
            HudPicker.Input w = new HudPicker.Input(); w.speed = 20; w.level = Advisor.WARN;
            w.text = "Ease off for the weather";
            check("long banners fit the lens", HudPicker.pick(w).length() <= 34);
        }
        {
            // traffic cameras along a straight route running north from (40.00, -75.70), about 1.1 km per 0.01 degree
            double[][] camRoute = new double[21][];
            for (int i = 0; i <= 20; i++) camRoute[i] = new double[]{40.00 + i * 0.005, -75.70};
            List<CamsAlong.Cam> camAll = new ArrayList<>();
            camAll.add(new CamsAlong.Cam("a", "near ahead", 40.020, -75.7003));     // ~2.2 km ahead, beside the road
            camAll.add(new CamsAlong.Cam("b", "far ahead", 40.080, -75.6995));      // ~8.9 km ahead
            camAll.add(new CamsAlong.Cam("c", "behind", 39.990, -75.70));           // behind the car
            camAll.add(new CamsAlong.Cam("d", "other road", 40.040, -75.6500));     // ~4 km to the side
            camAll.add(new CamsAlong.Cam("e", "too far on", 40.100, -75.70));       // beyond the reach
            List<CamsAlong.Cam> onRoute = CamsAlong.ahead(camRoute, 40.005, -75.70, camAll, 1500, 8000);
            check("cameras on the road ahead are kept, nearest first", onRoute.size() == 1 && onRoute.get(0).id.equals("a"));
            List<CamsAlong.Cam> wide = CamsAlong.ahead(camRoute, 40.005, -75.70, camAll, 1500, 9500);
            check("a farther reach adds the next camera in order", wide.size() == 2 && wide.get(0).id.equals("a") && wide.get(1).id.equals("b"));
            check("a camera behind or on another road is left out", wide.stream().noneMatch(k -> k.id.equals("c") || k.id.equals("d")));
            List<CamsAlong.Cam> free = CamsAlong.ahead(null, 40.005, -75.70, camAll, 1500, 5000);
            check("without a route the cameras close by are kept", free.size() >= 2 && free.get(0).ahead <= free.get(1).ahead);
            List<CamsAlong.Cam> twice = CamsAlong.merge(camAll, List.of(new CamsAlong.Cam("a", "dup", 1, 1), new CamsAlong.Cam("z", "new", 2, 2)));
            check("a camera seen in two searches is kept once", twice.size() == camAll.size() + 1);
            List<double[]> spots = CamsAlong.samples(camRoute, 40.005, -75.70, 3000, 9000);
            check("search points run ahead along the route", spots.size() == 4 && spots.get(3)[0] > spots.get(0)[0] + 0.02);
            check("no route searches around the car", CamsAlong.samples(null, 40.0, -75.7, 3000, 9000).size() == 1);
            check("summary names the count and nearest distance", CamsAlong.summary(wide, true).startsWith("2 cameras ahead, nearest 1.")
                    && CamsAlong.summary(new ArrayList<>(), true).isEmpty());
        }
        {
            // glasses stream: a real RTMP push from ffmpeg (skipped where ffmpeg is not installed)
            boolean haveFfmpeg = new java.io.File("/usr/local/bin/ffmpeg").exists() || new java.io.File("/usr/bin/ffmpeg").exists();
            if (haveFfmpeg) {
                final int[] rt = {0, 0, 0, 0};
                final String[] rtText = {""};
                final AvcConfig[] rtCfg = {null};
                final java.util.concurrent.CountDownLatch rtDone = new java.util.concurrent.CountDownLatch(1);
                RtmpServer rtServer = new RtmpServer(0, new RtmpServer.Listener() {
                    public void onPublish(String app, String key) { rtText[0] = app + "/" + key; }
                    public void onConfig(byte[] r) { rtCfg[0] = AvcConfig.parse(r); }
                    public void onVideo(byte[] d, int o, int l, long ms, boolean key) {
                        rt[0]++; if (key) rt[1]++;
                        if (rtCfg[0] == null || rtCfg[0].toStartCodes(d, o, l) == null) rt[2]++;
                    }
                    public void onProblem(String t) { rt[3]++; }
                    public void onClosed(String w) { rtDone.countDown(); }
                });
                int rtPort = rtServer.start();
                Process ff = new ProcessBuilder("ffmpeg", "-v", "error", "-re", "-f", "lavfi", "-i", "testsrc2=size=1280x720:rate=30", "-t", "2",
                        "-c:v", "libx264", "-preset", "ultrafast", "-g", "30", "-pix_fmt", "yuv420p", "-f", "flv", "rtmp://127.0.0.1:" + rtPort + "/live/dashcam")
                        .redirectErrorStream(true).start();
                ff.getInputStream().readAllBytes();
                ff.waitFor();
                rtDone.await(5, java.util.concurrent.TimeUnit.SECONDS);
                rtServer.stop();
                check("rtmp: publisher accepted with app and key", rtText[0].equals("live/dashcam"));
                check("rtmp: picture size read from the setup", rtCfg[0] != null && rtCfg[0].width == 1280 && rtCfg[0].height == 720 && rtCfg[0].lengthSize == 4);
                check("rtmp: about 60 pictures with keyframes, none damaged", rt[0] >= 55 && rt[1] >= 2 && rt[2] == 0 && rt[3] == 0);
            }
            check("avc: junk setup is refused", AvcConfig.parse(new byte[]{1, 2, 3}) == null && AvcConfig.parse(null) == null);
        }
        {
            // head-worn camera: distance must not depend on where the horizon is (head tilt)
            Tracker hw = new Tracker(); hw.headWorn = true; hw.focal = 0.55f; hw.aspect = 0.5625f; hw.center = 0.5f;
            float z = 30f, bw = hw.focal * 1.85f / z, bh = hw.focal * 1.55f / (z * hw.aspect);
            hw.horizon = 0.5f;
            float hwNear = hw.range("car", 0.5f - bw / 2, 0.5f - bh, 0.5f + bw / 2, 0.5f);
            hw.horizon = 0.1f;   // head tipped: a wrong horizon
            float hwTilt = hw.range("car", 0.5f - bw / 2, 0.5f - bh, 0.5f + bw / 2, 0.5f);
            check("head-worn: distance close to true and unchanged by tilt", Math.abs(hwNear - z) < 2f && Math.abs(hwNear - hwTilt) < 0.01f);
            float hwBad = hw.range("car", 0.5f - bw / 2, 0.5f - bh * 3, 0.5f + bw / 2, 0.5f);
            check("head-worn: disagreeing sizes (mirror/dash) are not trusted", Float.isNaN(hwBad));
            Tracker ph = new Tracker(); ph.focal = 0.55f; ph.aspect = 0.5625f; ph.horizon = 0.5f;
            check("phone camera: unchanged, still gives a distance", !Float.isNaN(ph.range("car", 0.5f - bw / 2, 0.5f - bh, 0.5f + bw / 2, 0.5f)));
        }
        System.out.println(fails + " failures"); System.exit(fails == 0 ? 0 : 1);
    }
}
