package com.mealrelay.exception;

/** A position that is not a real place on Earth (out of range, not a number). */
public class InvalidLocationException extends RuntimeException {

    public InvalidLocationException(String message) {
        super(message);
    }
}
