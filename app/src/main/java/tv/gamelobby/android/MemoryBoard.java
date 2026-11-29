package tv.gamelobby.android;

import java.util.Arrays;
import java.util.Random;

final class MemoryBoard {
    static final int PAIRS = 3;
    static final int SIZE = PAIRS * 2;

    private final int[] faces = new int[SIZE];
    private final boolean[] matched = new boolean[SIZE];
    private int first = -1;
    private int second = -1;

    MemoryBoard() {
        reset();
    }

    void reset() {
        Arrays.fill(matched, false);
        closePair();
        for (int i = 0; i < SIZE; i++) {
            faces[i] = i / 2;
        }
        Random random = new Random();
        for (int i = faces.length - 1; i > 0; i--) {
            int j = random.nextInt(i + 1);
            int face = faces[i];
            faces[i] = faces[j];
            faces[j] = face;
        }
    }

    int faceAt(int index) {
        return faces[index];
    }

    boolean isMatched(int index) {
        return matched[index];
    }

    boolean isRevealed(int index) {
        return isMatched(index) || index == first || index == second;
    }

    int matchedPairs() {
        int total = 0;
        for (boolean cardMatched : matched) {
            if (cardMatched) {
                total++;
            }
        }
        return total / 2;
    }

    boolean hasMismatch() {
        return second >= 0;
    }

    boolean flip(int index) {
        if (isRevealed(index) || hasMismatch()) {
            return false;
        }
        if (first < 0) {
            first = index;
        } else if (faces[first] == faces[index]) {
            matched[first] = true;
            matched[index] = true;
            closePair();
        } else {
            second = index;
        }
        return true;
    }

    void closePair() {
        first = -1;
        second = -1;
    }

    int[] save() {
        // The final three slots hold the matched-card mask and both face-up card indices.
        int[] state = Arrays.copyOf(faces, SIZE + 3);
        for (int i = 0; i < SIZE; i++) {
            if (matched[i]) {
                state[SIZE] |= 1 << i;
            }
        }
        state[SIZE + 1] = first;
        state[SIZE + 2] = second;
        return state;
    }

    void restore(int[] state) {
        if (state == null || state.length != SIZE + 3) {
            return;
        }
        System.arraycopy(state, 0, faces, 0, SIZE);
        for (int i = 0; i < SIZE; i++) {
            matched[i] = (state[SIZE] & (1 << i)) != 0;
        }
        first = state[SIZE + 1];
        second = state[SIZE + 2];
    }
}
