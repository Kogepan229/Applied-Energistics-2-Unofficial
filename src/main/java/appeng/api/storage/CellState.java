package appeng.api.storage;

/**
 * Current fill state of a storage cell.
 */
public enum CellState {

    ABSENT(0),
    EMPTY(0x00FF00),
    NOT_EMPTY(0x00AAFF),
    TYPES_FULL(0xFFAA00),
    FULL(0xFF0000);

    private final int stateColor;

    CellState(int stateColor) {
        this.stateColor = stateColor;
    }

    public int getStateColor() {
        return this.stateColor;
    }

    public static CellState fromOrdinal(int ordinal) {
        final CellState[] states = values();
        if (ordinal < 0 || ordinal >= states.length) {
            return ABSENT;
        }
        return states[ordinal];
    }
}
