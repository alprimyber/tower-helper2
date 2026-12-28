package t.h;

import java.util.Arrays;

public final class Solver {
    private static final float EDGE_MARGIN_RATIO = 0.16f;
    private static final double EDGE_PENALTY = 1.9;
    private static final double HYSTERESIS = 1.12;
    private static final long COOLDOWN_MS = 200L;

    private int[] lastContour = null;
    private int lastPieceHash = 0;
    private double lastBestScore = Double.NEGATIVE_INFINITY;
    private long lastSolveMs = 0L;
    private boolean forceRecalc = false;

    public static final class Result {
        public final boolean safe;
        public final int start;
        public final int land;
        public final int taps;

        public final int bestX;
        public final int bestY;
        public final int supportLeft;
        public final int supportRight;
        public final double score;
        public final int[] contour;

        public Result(
                boolean safe,
                int start,
                int land,
                int taps,
                int bestX,
                int bestY,
                int supportLeft,
                int supportRight,
                double score,
                int[] contour
        ) {
            this.safe = safe;
            this.start = start;
            this.land = land;
            this.taps = taps;
            this.bestX = bestX;
            this.bestY = bestY;
            this.supportLeft = supportLeft;
            this.supportRight = supportRight;
            this.score = score;
            this.contour = contour;
        }
    }

    public void onPieceChanged(int pieceHash) {
        if (pieceHash != 0 && pieceHash != lastPieceHash) {
            lastPieceHash = pieceHash;
            forceRecalc = true;
            lastBestScore = Double.NEGATIVE_INFINITY;
        }
    }

    public void reset() {
        lastContour = null;
        lastPieceHash = 0;
        lastBestScore = Double.NEGATIVE_INFINITY;
        lastSolveMs = 0L;
        forceRecalc = false;
    }

    public Result solve(int[] contour, int pieceWidth, int pieceHeight) {
        long now = System.currentTimeMillis();
        if (contour == null || contour.length == 0) {
            if (lastContour != null && lastContour.length > 0) {
                return fallbackResult(lastContour, pieceWidth, pieceHeight, lastBestScore, false);
            }
            return new Result(false, 0, 0, 0, 0, 0, 0, 0, 0.0, new int[0]);
        }

        int n = contour.length;
        int w = Math.max(1, Math.min(pieceWidth, n));
        int minHeight = Integer.MAX_VALUE;
        int maxHeight = Integer.MIN_VALUE;
        for (int h : contour) {
            if (h < minHeight) minHeight = h;
            if (h > maxHeight) maxHeight = h;
        }
        int heightSpan = Math.max(1, maxHeight - minHeight);

        int bestIdx = 0;
        int bestSupportLeft = 0;
        int bestSupportRight = Math.min(n - 1, w - 1);
        double bestScore = Double.NEGATIVE_INFINITY;

        for (int x = 0; x < n; x++) {
            int segLeft = x;
            int segRight = x;
            int baseY = contour[x];

            while (segLeft > 0 && Math.abs(contour[segLeft - 1] - baseY) <= Math.max(6, pieceHeight / 6)) {
                segLeft--;
            }
            while (segRight < n - 1 && Math.abs(contour[segRight + 1] - baseY) <= Math.max(6, pieceHeight / 6)) {
                segRight++;
            }

            int segWidth = segRight - segLeft + 1;
            if (segWidth < Math.max(2, w / 3)) continue;

            int edgeDist = Math.min(x - segLeft, segRight - x);
            float margin = Math.max(2f, segWidth * EDGE_MARGIN_RATIO);
            double edgePenalty = 0.0;
            if (edgeDist < margin) {
                double ratio = (margin - edgeDist) / margin;
                edgePenalty = EDGE_PENALTY * ratio * ratio;
            }

            double center = 0.5 * (segLeft + segRight);
            double centerBias = 1.0 - Math.min(1.0, Math.abs(x - center) / Math.max(1.0, 0.5 * segWidth));
            double heightNorm = (baseY - minHeight) / (double) heightSpan;
            double score = (segWidth / (double) n) * 2.0
                    + centerBias * 0.6
                    - heightNorm * 0.35
                    - edgePenalty;

            if (score > bestScore) {
                bestScore = score;
                bestIdx = x;
                bestSupportLeft = segLeft;
                bestSupportRight = segRight;
            }
        }

        if (bestScore == Double.NEGATIVE_INFINITY) {
            return fallbackResult(contour, w, pieceHeight, lastBestScore, false);
        }

        boolean pieceSwitched = forceRecalc || (lastContour != null && lastContour.length != n);
        boolean cooldownPassed = (now - lastSolveMs) >= COOLDOWN_MS;
        boolean clearlyBetter = bestScore > lastBestScore * HYSTERESIS;

        int[] outContour = Arrays.copyOf(contour, n);
        if (!pieceSwitched && lastContour != null && lastContour.length == n && !cooldownPassed && !clearlyBetter) {
            outContour = blendContour(lastContour, outContour);
        } else {
            forceRecalc = false;
            lastSolveMs = now;
            lastBestScore = bestScore;
        }

        lastContour = outContour;
        int dropY = Math.max(0, contour[bestIdx] - pieceHeight);
        int start = Math.max(0, bestSupportLeft);
        int land = Math.min(n - 1, bestSupportRight);
        int taps = Math.max(1, Math.min(4, (land - start) / Math.max(1, w / 2)));
        boolean safe = bestScore > 0.45 && (land - start) >= Math.max(2, w / 2);

        return new Result(
                safe,
                start,
                land,
                taps,
                bestIdx,
                dropY,
                bestSupportLeft,
                bestSupportRight,
                bestScore,
                outContour
        );
    }

    private Result fallbackResult(int[] contour, int w, int pieceHeight, double prevScore, boolean safe) {
        int n = contour.length;
        int bestIdx = n / 2;
        int bestVal = Integer.MAX_VALUE;
        for (int i = 0; i < n; i++) {
            if (contour[i] < bestVal) {
                bestVal = contour[i];
                bestIdx = i;
            }
        }
        int left = Math.max(0, bestIdx - w / 2);
        int right = Math.min(n - 1, bestIdx + w / 2);
        int dropY = Math.max(0, bestVal - pieceHeight);
        int taps = Math.max(1, (right - left) / Math.max(1, w / 2));
        int[] copy = Arrays.copyOf(contour, n);
        return new Result(safe, left, right, taps, bestIdx, dropY, left, right, prevScore, copy);
    }

    private int[] blendContour(int[] prev, int[] curr) {
        int[] blended = new int[curr.length];
        for (int i = 0; i < curr.length; i++) {
            blended[i] = (prev[i] + curr[i]) / 2;
        }
        return blended;
    }
}
