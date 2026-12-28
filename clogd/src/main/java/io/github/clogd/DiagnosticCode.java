package io.github.clogd;

/** One of the spec's normative codes: E_ for errors, W_ for warnings. */
public enum DiagnosticCode {
    UNBALANCED("E_UNBALANCED"),
    MISSING_SEPARATOR("E_MISSING_SEPARATOR"),
    UNKNOWN_LEVEL("E_UNKNOWN_LEVEL"),
    INVALID_LEVEL_RANGE("E_INVALID_LEVEL_RANGE"),
    INVALID_ITEM("E_INVALID_ITEM"),
    EMPTY_NAME("E_EMPTY_NAME"),
    UNKNOWN_GROUP("E_UNKNOWN_GROUP"),
    RECURSIVE_GROUP("E_RECURSIVE_GROUP"),
    VETO_IN_GROUP("E_VETO_IN_GROUP"),
    INVALID_FIELD_BLOCK("E_INVALID_FIELD_BLOCK"),
    INVALID_FIELD_FILTER("E_INVALID_FIELD_FILTER"),
    INVALID_REGEX("E_INVALID_REGEX"),
    SECTION_NO_KEY("E_SECTION_NO_KEY"),
    SECTION_EMPTY_KEY("E_SECTION_EMPTY_KEY"),
    SECTION_MIXED_KEYS("E_SECTION_MIXED_KEYS"),
    RESERVED_SINK("E_RESERVED_SINK"),
    INVALID_NAME("E_INVALID_NAME"),
    UNSUPPORTED("E_UNSUPPORTED"),
    UNKNOWN_SINK("W_UNKNOWN_SINK"),
    UNKNOWN_VARIABLE("W_UNKNOWN_VARIABLE"),
    NONPORTABLE_REGEX("W_NONPORTABLE_REGEX");

    private final String code;

    DiagnosticCode(String code) {
        this.code = code;
    }

    /** The code as the spec writes it, such as "E_UNKNOWN_LEVEL". */
    public String code() {
        return code;
    }

    /** Whether the code is an error (E_) rather than a warning (W_). */
    public boolean isError() {
        return code.startsWith("E_");
    }

    @Override
    public String toString() {
        return code;
    }
}
