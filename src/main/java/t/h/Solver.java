package t.h;

import java.util.List;

public final class Solver {
    private static final float MARGIN_PX = 28f;
    private static final float EDGE_PENALTY = 1.9f;
    private static final float HYSTERESIS = 1.12f;
    private static final float MIN_MOVE_PX = 14f;
    private static final long COOLDOWN_MS = 200L;
    private static final float EMA_ALPHA = 0.45f;

    private Float lastX = null;
    private Float lastY = null;
    private double lastScore = Double.NEGATIVE_INFINITY;
    private long lastUpdateMs = 0L;
    private int lastPieceSignature = 0;
    private boolean forceNextUpdate = false;

    public static final class Candidate {
        public final float x;
        public final float y;
        public final float supportLeft;
        public final float supportRight;
        public final double baseStability;   // 0..1
        public final double contactFill;     // 0..1 доля реальных пикселей опоры
        public final float towerHeightNorm;  // 0..1 относительная высота башни

        public Candidate(
                float x,
                float y,
                float supportLeft,
                float supportRight,
                double baseStability,
                double contactFill,
                float towerHeightNorm
        ) {
            this.x = x;
            this.y = y;
            this.supportLeft = supportLeft;
            this.supportRight = supportRight;
            this.baseStability = baseStability;
            this.contactFill = contactFill;
            this.towerHeightNorm = towerHeightNorm;
        }
    }

    /**
     * Вызывай при появлении нового животного в зоне дропа.
     * Если силуэт реально сменился — контур обновится на ближайшем кадре без ожидания кулдауна.
     */
    public void onPieceSignature(int pieceSignature) {
        if (pieceSignature != 0 && pieceSignature != lastPieceSignature) {
            lastPieceSignature = pieceSignature;
            forceNextUpdate = true;
            lastScore = Double.NEGATIVE_INFINITY;
        }
    }

    public Candidate pickBest(List<Candidate> candidates, long nowMs) {
        if (candidates == null || candidates.isEmpty()) {
            // Важно: не возвращать null молча, если уже был прошлый контур на безопасной высоте,
            // но при полном провале детекции лучше отдать fallback, а не "ничего не делать".
            return (lastX != null && lastY != null)
                    ? new Candidate(lastX, lastY, lastX - 20f, lastX + 20f, 0.2, 0.2, 0.5f)
                    : null;
        }

        Candidate best = null;
        double bestScore = Double.NEGATIVE_INFINITY;

        for (Candidate c : candidates) {
            double score = scoreCandidate(c);
            if (score > bestScore) {
                bestScore = score;
                best = c;
            }
        }

        // Фолбэк для высокой башни: если все кандидаты отсеялись по жёстким порогам,
        // берём наименее рискованный вместо пустого ответа.
        if (best == null) {
            best = pickFallback(candidates);
            bestScore = scoreFallback(best);
        }

        if (lastX == null || lastY == null || forceNextUpdate) {
            forceNextUpdate = false;
            accept(best, bestScore, nowMs);
            return best;
        }

        float dist = (float) Math.hypot(best.x - lastX, best.y - lastY);
        boolean cooldownPassed = (nowMs - lastUpdateMs) >= COOLDOWN_MS;
        boolean clearlyBetter = bestScore > lastScore * HYSTERESIS;

        if ((dist >= MIN_MOVE_PX && (clearlyBetter || cooldownPassed)) || clearlyBetter) {
            float sx = lastX + EMA_ALPHA * (best.x - lastX);
            float sy = lastY + EMA_ALPHA * (best.y - lastY);
            Candidate smoothed = new Candidate(
                    sx,
                    sy,
                    best.supportLeft,
                    best.supportRight,
                    best.baseStability,
                    best.contactFill,
                    best.towerHeightNorm
            );
            accept(smoothed, bestScore, nowMs);
            return smoothed;
        }

        return new Candidate(
                lastX,
                lastY,
                best.supportLeft,
                best.supportRight,
                best.baseStability,
                best.contactFill,
                best.towerHeightNorm
        );
    }

    private double scoreCandidate(Candidate c) {
        float width = c.supportRight - c.supportLeft;
        if (width <= 2f) return Double.NEGATIVE_INFINITY;

        float edgeDist = Math.min(c.x - c.supportLeft, c.supportRight - c.x);
        if (edgeDist <= 0f) return Double.NEGATIVE_INFINITY;

        double edgePenalty = 0.0;
        if (edgeDist < MARGIN_PX) {
            double ratio = (MARGIN_PX - edgeDist) / MARGIN_PX;
            edgePenalty = EDGE_PENALTY * ratio * ratio;
        }

        float center = 0.5f * (c.supportLeft + c.supportRight);
        double centerBias = 1.0 - Math.min(1.0, Math.abs(c.x - center) / (0.5 * width));
        double widthBonus = Math.min(0.6, width / 220.0);
        double heightRisk = c.towerHeightNorm * 0.35; // на большой высоте сильнее ценим плотный контакт

        return c.baseStability * 1.2
                + c.contactFill * (0.5 + heightRisk)
                + widthBonus
                + 0.25 * centerBias
                - edgePenalty;
    }

    private Candidate pickFallback(List<Candidate> candidates) {
        Candidate best = candidates.get(0);
        double bestVal = scoreFallback(best);
        for (int i = 1; i < candidates.size(); i++) {
            Candidate c = candidates.get(i);
            double v = scoreFallback(c);
            if (v > bestVal) {
                bestVal = v;
                best = c;
            }
        }
        return best;
    }

    private double scoreFallback(Candidate c) {
        float width = Math.max(1f, c.supportRight - c.supportLeft);
        float center = 0.5f * (c.supportLeft + c.supportRight);
        return c.contactFill - Math.abs(c.x - center) / width;
    }

    private void accept(Candidate c, double score, long nowMs) {
        lastX = c.x;
        lastY = c.y;
        lastScore = score;
        lastUpdateMs = nowMs;
    }

    public void reset() {
        lastX = null;
        lastY = null;
        lastScore = Double.NEGATIVE_INFINITY;
        lastUpdateMs = 0L;
        lastPieceSignature = 0;
        forceNextUpdate = false;
    }
}
