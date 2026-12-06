//! The head unit's own microphone, carried on the advertised `av_input` channel (spec
//! §2.1 and §5.2 as amended). [`MicLink`] is shared by the app, which asks for the
//! microphone while it listens and reads the PCM that arrives, and the session thread,
//! which turns those asks into wire messages and hands over what the head unit records.
//!
//! The audio never passes through Android's audio stack: it is bytes on the projection
//! link, so the platform's background-capture restrictions do not apply to it.
//!
//! On the wire, once the channel is open and its AV setup accepted:
//!
//! ```text
//! -> VoiceSessionNotification { START }        control channel, id 0x0011
//! -> AVInputOpenRequest { open: true, max_unacked: 1 }   id 0x8005
//! <- AVInputOpenResponse { session, value }               id 0x8006
//! <- media (0x0000: 8-byte timestamp + PCM, or 0x0001: PCM)   -> AVMediaAck { session, 1 }
//! -> AVInputOpenRequest { open: false }
//! -> VoiceSessionNotification { END }
//! ```
//!
//! The vendored schema subset has no message for the open request and response or the
//! voice notification, so they are written and read field by field here. Field meanings
//! follow aasdk's `AVInputOpenRequest`/`AVInputOpenResponse`. Both response fields are kept
//! in the report, since aasdk's reading of them is unconfirmed and no head unit here has
//! answered one yet.
use std::{
    collections::VecDeque,
    fmt,
    sync::{Arc, Condvar, Mutex, MutexGuard, PoisonError},
    time::{Duration, Instant},
};

/// PCM bytes held for the app: 2 s at 16 kHz mono 16-bit. Older audio is dropped and
/// counted, so a reader that stalls hears the newest speech rather than a growing delay.
pub const BUFFER_LIMIT: usize = 64 * 1024;

/// The head unit's microphone format, from its `av_input` descriptor. The app converts to
/// what its recognizer wants; nothing is renegotiated.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct MicFormat {
    pub channel: u8,
    pub sample_rate: u32,
    pub bit_depth: u32,
    pub channel_count: u32,
}

impl fmt::Display for MicFormat {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        write!(
            f,
            "channel={} sample_rate={} bit_depth={} channels={}",
            self.channel, self.sample_rate, self.bit_depth, self.channel_count
        )
    }
}

/// What one [`MicLink::read`] produced.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum MicRead {
    /// This many bytes were copied out.
    Data(usize),
    /// Nothing arrived within the timeout; the microphone is still asked for.
    Timeout,
    /// The microphone is not asked for, or is gone for this session.
    Closed,
}

#[derive(Default)]
struct State {
    wanted: bool,
    ended: bool,
    buffer: VecDeque<u8>,
    dropped: u64,
}

/// See the module documentation.
#[derive(Default)]
pub struct MicLink {
    state: Mutex<State>,
    ready: Condvar,
    waker: Mutex<Option<Arc<dyn Fn() + Send + Sync>>>,
}

impl fmt::Debug for MicLink {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        f.debug_struct("MicLink").finish_non_exhaustive()
    }
}

fn lock<T>(mutex: &Mutex<T>) -> MutexGuard<'_, T> {
    mutex.lock().unwrap_or_else(PoisonError::into_inner)
}

impl MicLink {
    /// Wakes the session thread when the app asks for or releases the microphone. Set once
    /// by the transport owner.
    pub fn set_waker(&self, waker: Arc<dyn Fn() + Send + Sync>) {
        *lock(&self.waker) = Some(waker);
    }

    fn wake(&self) {
        let waker = lock(&self.waker).clone();
        if let Some(waker) = waker {
            waker();
        }
    }

    /// App thread: ask for the microphone. Anything buffered from an earlier listen is
    /// dropped. Returns false when the microphone is gone for this session.
    pub fn open(&self) -> bool {
        {
            let mut s = lock(&self.state);
            if s.ended {
                return false;
            }
            s.wanted = true;
            s.buffer.clear();
        }
        self.wake();
        true
    }

    /// App thread: release the microphone. A blocked [`MicLink::read`] returns
    /// [`MicRead::Closed`].
    pub fn close(&self) {
        {
            let mut s = lock(&self.state);
            s.wanted = false;
            s.buffer.clear();
        }
        self.ready.notify_all();
        self.wake();
    }

    /// App thread: copy out what has arrived, waiting up to `timeout` for the first byte.
    pub fn read(&self, out: &mut [u8], timeout: Duration) -> MicRead {
        let deadline = Instant::now() + timeout;
        let mut s = lock(&self.state);
        loop {
            if s.ended || !s.wanted {
                return MicRead::Closed;
            }
            if !s.buffer.is_empty() {
                let n = out.len().min(s.buffer.len());
                for (slot, byte) in out.iter_mut().zip(s.buffer.drain(..n)) {
                    *slot = byte;
                }
                return MicRead::Data(n);
            }
            let left = deadline.saturating_duration_since(Instant::now());
            if left.is_zero() {
                return MicRead::Timeout;
            }
            s = self
                .ready
                .wait_timeout(s, left)
                .unwrap_or_else(PoisonError::into_inner)
                .0;
        }
    }

    /// Session thread: whether the app is listening.
    pub(crate) fn wanted(&self) -> bool {
        let s = lock(&self.state);
        s.wanted && !s.ended
    }

    /// Session thread: PCM from the head unit. Kept only while the app is listening.
    pub(crate) fn deliver(&self, pcm: &[u8]) {
        {
            let mut s = lock(&self.state);
            if !s.wanted || s.ended {
                return;
            }
            s.buffer.extend(pcm);
            let over = s.buffer.len().saturating_sub(BUFFER_LIMIT);
            if over > 0 {
                s.buffer.drain(..over);
                s.dropped += over as u64;
            }
        }
        self.ready.notify_all();
    }

    /// Session thread: the channel closed or the session ended. Final for this link.
    pub(crate) fn end(&self) {
        {
            let mut s = lock(&self.state);
            s.ended = true;
            s.wanted = false;
            s.buffer.clear();
        }
        self.ready.notify_all();
    }

    /// Bytes dropped because the app read too slowly.
    pub fn dropped(&self) -> u64 {
        lock(&self.state).dropped
    }
}

/// A complete message: the big-endian id, then the body.
pub(crate) fn message(id: u16, body: Vec<u8>) -> Vec<u8> {
    let mut out = id.to_be_bytes().to_vec();
    out.extend(body);
    out
}

/// `AVInputOpenRequest { open, max_unacked }` body (after the id): field 1 the open flag,
/// field 4 the window, sent only when opening.
pub(crate) fn open_request(open: bool) -> Vec<u8> {
    if open {
        vec![0x08, 0x01, 0x20, 0x01]
    } else {
        vec![0x08, 0x00]
    }
}

/// `VoiceSessionNotification { status }` body: 1 start, 2 end.
pub(crate) fn voice_notification(start: bool) -> Vec<u8> {
    vec![0x08, if start { 1 } else { 2 }]
}

/// Varint fields 1 and 2 of an `AVInputOpenResponse` body, as read; anything else is
/// skipped. aasdk names them `session` and `value`.
pub(crate) fn open_response(body: &[u8]) -> (Option<i64>, Option<i64>) {
    let (mut first, mut second) = (None, None);
    let mut at = 0;
    while at < body.len() {
        let Some((key, next)) = varint(body, at) else {
            break;
        };
        at = next;
        match key & 7 {
            0 => {
                let Some((value, next)) = varint(body, at) else {
                    break;
                };
                at = next;
                // Negative int32 values arrive as ten-byte two's complement varints.
                let value = value as i64;
                match key >> 3 {
                    1 => first = Some(value),
                    2 => second = Some(value),
                    _ => {}
                }
            }
            2 => {
                let Some((len, next)) = varint(body, at) else {
                    break;
                };
                at = next.saturating_add(len as usize);
            }
            5 => at += 4,
            1 => at += 8,
            _ => break,
        }
    }
    (first, second)
}

fn varint(body: &[u8], mut at: usize) -> Option<(u64, usize)> {
    let mut value = 0u64;
    for shift in (0..64).step_by(7) {
        let byte = *body.get(at)?;
        at += 1;
        value |= u64::from(byte & 0x7f) << shift;
        if byte & 0x80 == 0 {
            return Some((value, at));
        }
    }
    None
}

/// The report's microphone lines. Counts and timings only: no audio.
#[derive(Debug, Clone, Default, PartialEq, Eq)]
pub struct MicReport {
    pub requested: bool,
    pub channel: Option<u8>,
    pub format: Option<String>,
    pub open: bool,
    pub refused: bool,
    pub setup_status: Option<i32>,
    pub setup_at: Option<Duration>,
    /// Open requests sent, one per listen, and closes sent.
    pub opens: u64,
    pub closes: u64,
    pub open_responses: u64,
    /// The latest open response's fields 1 and 2.
    pub response_first: Option<i64>,
    pub response_second: Option<i64>,
    pub units: u64,
    pub bytes: u64,
    pub acks: u64,
    /// From the latest open request to its first media unit.
    pub first_unit_ms: Option<u128>,
    pub unhandled: u64,
    /// The latest message nothing here reads: its id and up to 16 body bytes in hex. What
    /// the head unit sends on this channel beyond the known messages is still a question.
    pub unhandled_last: Option<String>,
    pub dropped_bytes: u64,
}

impl fmt::Display for MicReport {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        fn opt<T: fmt::Display>(v: &Option<T>) -> String {
            v.as_ref().map_or("-".into(), ToString::to_string)
        }
        writeln!(
            f,
            "car_mic_requested={} car_mic_channel={} car_mic_format={} car_mic_open={} \
             car_mic_refused={} car_mic_setup_status={} car_mic_setup_ms={}",
            self.requested,
            opt(&self.channel),
            self.format.as_deref().unwrap_or("-"),
            self.open,
            self.refused,
            opt(&self.setup_status),
            opt(&self.setup_at.map(|d| d.as_millis())),
        )?;
        writeln!(
            f,
            "car_mic_opens={} car_mic_closes={} car_mic_open_responses={} \
             car_mic_response_field1={} car_mic_response_field2={} car_mic_units={} \
             car_mic_bytes={} car_mic_acks={} car_mic_first_unit_ms={} car_mic_unhandled={} \
             car_mic_dropped_bytes={}",
            self.opens,
            self.closes,
            self.open_responses,
            opt(&self.response_first),
            opt(&self.response_second),
            self.units,
            self.bytes,
            self.acks,
            opt(&self.first_unit_ms),
            self.unhandled,
            self.dropped_bytes,
        )?;
        writeln!(
            f,
            "car_mic_unhandled_last={}",
            self.unhandled_last.as_deref().unwrap_or("-")
        )
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::thread;

    #[test]
    fn read_waits_for_audio_and_closes_with_the_listen() {
        let link = Arc::new(MicLink::default());
        let mut out = [0u8; 8];
        assert_eq!(
            link.read(&mut out, Duration::ZERO),
            MicRead::Closed,
            "not asked for"
        );
        assert!(link.open());
        assert_eq!(
            link.read(&mut out, Duration::from_millis(5)),
            MicRead::Timeout
        );
        let session = link.clone();
        let feeder = thread::spawn(move || {
            thread::sleep(Duration::from_millis(20));
            session.deliver(&[1, 2, 3]);
        });
        assert_eq!(
            link.read(&mut out, Duration::from_secs(5)),
            MicRead::Data(3)
        );
        assert_eq!(&out[..3], &[1, 2, 3]);
        feeder.join().unwrap();
        link.close();
        link.deliver(&[4]);
        assert_eq!(link.read(&mut out, Duration::ZERO), MicRead::Closed);
        assert!(link.open());
        assert_eq!(
            link.read(&mut out, Duration::ZERO),
            MicRead::Timeout,
            "nothing old"
        );
        link.end();
        assert_eq!(link.read(&mut out, Duration::from_secs(5)), MicRead::Closed);
        assert!(!link.open(), "gone for the session");
    }

    #[test]
    fn a_slow_reader_keeps_the_newest_audio() {
        let link = MicLink::default();
        link.open();
        link.deliver(&vec![1u8; BUFFER_LIMIT]);
        link.deliver(&[2u8; 10]);
        assert_eq!(link.dropped(), 10);
        let mut out = vec![0u8; BUFFER_LIMIT];
        assert_eq!(
            link.read(&mut out, Duration::ZERO),
            MicRead::Data(BUFFER_LIMIT)
        );
        assert_eq!(&out[BUFFER_LIMIT - 10..], &[2u8; 10]);
    }

    #[test]
    fn open_response_fields_read_both_ways() {
        assert_eq!(open_response(&[0x08, 0x05, 0x10, 0x00]), (Some(5), Some(0)));
        // A negative status as a ten-byte varint, after a length-delimited field.
        let mut body = vec![0x1a, 0x01, 0xff, 0x08];
        body.extend([0xf9, 0xff, 0xff, 0xff, 0xff, 0xff, 0xff, 0xff, 0xff, 0x01]);
        assert_eq!(open_response(&body), (Some(-7), None));
        assert_eq!(open_response(&[]), (None, None));
    }
}
