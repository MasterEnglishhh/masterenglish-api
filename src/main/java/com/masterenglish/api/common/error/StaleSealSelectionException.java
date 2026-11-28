package com.masterenglish.api.common.error;

/**
 * Thrown when concurrent content updates invalidate unlocked candidate units between candidate
 * selection and canonical row-level locking during attempt sealing.
 */
public class StaleSealSelectionException extends RuntimeException {

    public StaleSealSelectionException(String message) {
        super(message);
    }
}
