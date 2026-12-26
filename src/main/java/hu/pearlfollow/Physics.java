package hu.pearlfollow;

import java.util.List;

/** A szerver pearl fizikája: kezdősebesség + gravitáció (a légellenállás 0.99). */
final class Physics {
    static final double DRAG = 0.99;
    double speed = 1.5, gravity = 0.03; // vanilla kiindulás

    record Sample(double pitch, double dist, double dy) {}
    record Hit(double error, int ticks) {}

    /** Mekkora a magasságkülönbség a célhoz képest, amikor a pearl eléri a vízszintes távot. */
    static Hit simulate(double speed, double g, double pitch, double dist, double dy) {
        double r = Math.toRadians(pitch);
        double vh = speed * Math.cos(r), vy = -speed * Math.sin(r);
        double h = 0, y = 0;
        for (int t = 1; t <= 200; t++) {
            double nh = h + vh, ny = y + vy;
            vh *= DRAG;
            vy = vy * DRAG - g; // 1.20.1: előbb mozog, utána lassul
            if (nh >= dist) {
                double f = (dist - h) / (nh - h);
                return new Hit(Math.abs(y + f * (ny - y) - dy), t);
            }
            h = nh;
            y = ny;
        }
        return new Hit(1000, 200);
    }

    void fit(List<Sample> samples) {
        double best = Double.MAX_VALUE;
        for (double s = 0.5; s <= 4.0; s += 0.02) {
            for (double g = 0.005; g <= 0.12; g += 0.001) {
                double sum = 0;
                for (Sample x : samples) {
                    double e = simulate(s, g, x.pitch, x.dist, x.dy).error;
                    sum += e * e;
                }
                if (sum < best) {
                    best = sum;
                    speed = s;
                    gravity = g;
                }
            }
        }
    }

    /** A leggyorsabb szög, ami eltalálja a célt; NaN, ha nem elérhető. */
    double solvePitch(double dist, double dy) {
        double bestPitch = Double.NaN;
        int bestTicks = Integer.MAX_VALUE;
        for (double p = -89; p <= 89; p += 0.2) {
            Hit h = simulate(speed, gravity, p, dist, dy);
            if (h.error < 0.6 && h.ticks < bestTicks) {
                bestTicks = h.ticks;
                bestPitch = p;
            }
        }
        return bestPitch;
    }
}
