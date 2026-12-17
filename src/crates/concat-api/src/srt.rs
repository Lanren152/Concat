// SPDX-License-Identifier: AGPL-3.0-or-later
// SPDX-FileCopyrightText: 2026 Jareer Abdullah

//! SubRip subtitles, for the API: the `.srt` files a phone imports and
//! exports. The desktop's reader and writer are in the window crate; this
//! is the same format, kept beside the requests that use it so a caller
//! without a window can read and write one.

use concat_doc::{TICKS_PER_SECOND, Tick};

/// Ticks in a millisecond.
const TICKS_PER_MS: i64 = TICKS_PER_SECOND / 1000;

/// One subtitle: when it comes up and goes, and its words, a line break
/// between each of its lines.
#[derive(Clone, Debug, PartialEq)]
pub struct Cue {
    pub start: Tick,
    pub end: Tick,
    pub text: String,
}

/// Every cue in a file's text, in the file's order. Reading is lenient,
/// as players are: a missing counter, a full stop for the comma, a
/// byte-order mark, Windows line ends and whatever follows the end time
/// on its line are all taken. A block with no timing line is passed over.
pub fn parse(text: &str) -> Vec<Cue> {
    let text = text.strip_prefix('\u{feff}').unwrap_or(text);
    let mut cues = Vec::new();
    let mut lines = text
        .lines()
        .map(|line| line.trim_end_matches('\r'))
        .peekable();
    while lines.peek().is_some() {
        let mut block = Vec::new();
        for line in lines.by_ref() {
            if line.trim().is_empty() {
                if block.is_empty() {
                    continue;
                }
                break;
            }
            block.push(line);
        }
        let Some(at) = block.iter().position(|line| timing(line).is_some()) else {
            continue;
        };
        let Some((start, end)) = timing(block[at]) else {
            continue;
        };
        let words: Vec<&str> = block[at + 1..].iter().map(|line| line.trim_end()).collect();
        cues.push(Cue {
            start,
            end,
            text: words.join("\n"),
        });
    }
    cues
}

/// The two times of a timing line, if it is one.
fn timing(line: &str) -> Option<(Tick, Tick)> {
    let (from, rest) = line.split_once("-->")?;
    let to = rest.split_whitespace().next()?;
    Some((time(from.trim())?, time(to)?))
}

/// `HH:MM:SS,mmm` - or with a full stop - as a tick.
fn time(text: &str) -> Option<Tick> {
    let (clock, fraction) = text.split_once([',', '.']).unwrap_or((text, "0"));
    let mut parts = clock.split(':');
    let (hours, minutes, seconds) = (parts.next()?, parts.next()?, parts.next()?);
    if parts.next().is_some() {
        return None;
    }
    let number = |digits: &str| -> Option<i64> {
        (!digits.is_empty() && digits.chars().all(|c| c.is_ascii_digit()))
            .then(|| digits.parse().ok())
            .flatten()
    };
    let (hours, minutes, seconds) = (number(hours)?, number(minutes)?, number(seconds)?);
    let fraction = fraction.get(..fraction.len().min(3))?;
    let millis = number(fraction)? * 10_i64.pow(3 - fraction.len() as u32);
    let total = ((hours * 60 + minutes) * 60 + seconds)
        .checked_mul(1000)?
        .checked_add(millis)?;
    Some(Tick::new(total.checked_mul(TICKS_PER_MS)?))
}

/// A tick as `HH:MM:SS,mmm`, to the nearest millisecond; before zero is
/// zero.
fn clock(t: Tick) -> String {
    let millis = (t.get().max(0) + TICKS_PER_MS / 2) / TICKS_PER_MS;
    let (seconds, millis) = (millis / 1000, millis % 1000);
    format!(
        "{:02}:{:02}:{:02},{millis:03}",
        seconds / 3600,
        seconds / 60 % 60,
        seconds % 60
    )
}

/// Cues as a SubRip file, numbered from one. A blank line inside a cue's
/// words would end it early in any reader, so it is left out.
pub fn write(cues: &[Cue]) -> String {
    let mut out = String::new();
    for (index, cue) in cues.iter().enumerate() {
        out.push_str(&format!(
            "{}\n{} --> {}\n",
            index + 1,
            clock(cue.start),
            clock(cue.end)
        ));
        for line in cue.text.lines().filter(|line| !line.trim().is_empty()) {
            out.push_str(line);
            out.push('\n');
        }
        out.push('\n');
    }
    out
}

#[cfg(test)]
mod tests {
    use super::*;

    fn ms(millis: i64) -> Tick {
        Tick::new(millis * TICKS_PER_MS)
    }

    #[test]
    fn a_file_reads_as_its_cues() {
        let cues = parse(
            "\u{feff}1\r\n00:00:01,000 --> 00:00:02,500\r\nHello\r\nthere\r\n\r\n\
             2\r\n00:01:02.05 --> 00:01:03,000 X1:10 X2:20\r\nAgain\r\n",
        );
        assert_eq!(
            cues,
            vec![
                Cue {
                    start: ms(1000),
                    end: ms(2500),
                    text: "Hello\nthere".into(),
                },
                Cue {
                    start: ms(62_050),
                    end: ms(63_000),
                    text: "Again".into(),
                },
            ]
        );
    }

    #[test]
    fn a_written_file_reads_back_as_its_cues() {
        let cues = vec![Cue {
            start: ms(1000),
            end: ms(2500),
            text: "Hello\nthere".into(),
        }];
        assert_eq!(parse(&write(&cues)), cues);
    }
}
