//! One fixed maneuver with lanes, for a lab receiver to decode.
//!
//! The scripted sequence has no lanes and must not: it is what a vehicle's cluster is shown
//! when no road is being followed. This stands in for the app's guidance loop instead, so the
//! lane messages can be read back by a decoder this project did not write.
use aap_session::navigation::{Guidance, GuidanceLink, Lane, LaneDirection, RouteState};

/// `ManeuverType` for a normal right turn.
const TURN_RIGHT: i32 = 8;

/// Left only; straight on; straight or right, taken right; right, taken. As `LaneShape`s.
const LANES: [&[(i32, bool)]; 4] = [
    &[(4, false)],
    &[(1, false)],
    &[(1, false), (5, true)],
    &[(5, true)],
];

/// A link holding the maneuver, 200 m ahead and never nearer.
pub fn guidance() -> GuidanceLink {
    let lanes = LANES
        .iter()
        .map(|directions| Lane {
            directions: directions
                .iter()
                .map(|&(shape, recommended)| LaneDirection::new(shape, recommended))
                .collect(),
        })
        .collect();
    let link = GuidanceLink::default();
    link.publish(RouteState::Guiding(
        Guidance::live(1, TURN_RIGHT, None, "Turn right", 200.0, 20, 1000.0, 100).with_lanes(lanes),
    ));
    link
}
