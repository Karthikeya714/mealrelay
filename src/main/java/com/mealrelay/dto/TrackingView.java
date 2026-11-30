package com.mealrelay.dto;

/**
 * What a recipient sees about a volunteer who is bringing food. Nothing here is a promise: the position is the last
 * one the volunteer's device sent, and the arrival time is a road estimate without traffic ({@code ROAD}) or, when
 * the routing service cannot be reached, a rough estimate from the straight line ({@code ROUGH}).
 *
 * @param state       NOT_ON_THE_WAY (nothing to track), WAITING_FOR_LOCATION (on the way, not sharing yet),
 *                    LIVE (recent position) or STALE (the last position is old, so no arrival time is given)
 * @param etaSource   ROAD or ROUGH, null when there is no arrival time
 */
public record TrackingView(
        State state,
        String volunteerName,
        Double latitude,
        Double longitude,
        Integer accuracyMeters,
        Long secondsSinceUpdate,
        Double destinationLatitude,
        Double destinationLongitude,
        String destinationName,
        Integer etaMinutes,
        Double distanceKm,
        EtaSource etaSource,
        String message) {

    public enum State { NOT_ON_THE_WAY, WAITING_FOR_LOCATION, LIVE, STALE }

    public enum EtaSource { ROAD, ROUGH }
}
