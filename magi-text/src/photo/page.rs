//! A photo's rows as the app hands them over and takes them back (PhotoPage.java): texts with separators, a float as the
//! bits of its value.
use super::grid::{Grid, Rule};
use super::{lines, marks, order, Char, Line, Row};
use std::fmt::Write;

/// between the fields of a row, the rows of a list, the parts of an answer
const FIELD: char = '\u{1f}';
const ROW: char = '\u{1e}';
const PART: &str = "\u{1d}";

/// block, text, left, top, right, bottom, 8 corners; then for each character its text, box, sureness and 1 crossed out
/// + 2 perhaps
fn read_row(row: &str) -> Option<Row> {
    let mut f = row.split(FIELD);
    let int = |f: &mut std::str::Split<char>| f.next()?.parse::<i32>().ok();
    let block = int(&mut f)?;
    let text = f.next()?;
    let place = [int(&mut f)?, int(&mut f)?, int(&mut f)?, int(&mut f)?];
    let mut corners = [0.0; 8];
    for c in &mut corners {
        *c = float(int(&mut f)?);
    }
    let mut chars = Vec::new();
    while let Some(text) = f.next() {
        let [left, top, right, bottom] = [int(&mut f)?, int(&mut f)?, int(&mut f)?, int(&mut f)?];
        let (sure, marks) = (float(int(&mut f)?), int(&mut f)?);
        let text = text.to_string();
        let (struck, maybe) = (marks & 1 != 0, marks & 2 != 0);
        chars.push(Char {
            text,
            left,
            top,
            right,
            bottom,
            sure,
            struck,
            maybe,
        });
    }
    let line = Line::new(text, place, chars).with(corners);
    Some(Row::new(block, line))
}

fn float(bits: i32) -> f32 {
    f32::from_bits(bits as u32)
}

pub fn read_rows(rows: &str) -> Option<Vec<Row>> {
    if rows.is_empty() {
        return Some(Vec::new());
    }
    rows.split(ROW).map(read_row).collect()
}

pub fn write_rows(rows: &[Row]) -> String {
    let mut out = String::new();
    for (i, r) in rows.iter().enumerate() {
        if i > 0 {
            out.push(ROW);
        }
        let l = &r.line;
        let _ = write!(out, "{}{FIELD}{}", r.block, l.text);
        for n in [l.left, l.top, l.right, l.bottom] {
            let _ = write!(out, "{FIELD}{n}");
        }
        for c in l.corners {
            let _ = write!(out, "{FIELD}{}", c.to_bits() as i32);
        }
        for c in &l.chars {
            let marks = i32::from(c.struck) + 2 * i32::from(c.maybe);
            let _ = write!(out, "{FIELD}{}", c.text);
            for n in [
                c.left,
                c.top,
                c.right,
                c.bottom,
                c.sure.to_bits() as i32,
                marks,
            ] {
                let _ = write!(out, "{FIELD}{n}");
            }
        }
    }
    out
}

/// The lines across, then those down: at, lean, length, and a "1" or "0" for each piece.
pub fn write_grid(g: &Grid) -> String {
    let rule = |r: &Rule| {
        let drawn: String = r.drawn.iter().map(|d| if *d { '1' } else { '0' }).collect();
        format!(
            "{}{FIELD}{}{FIELD}{}{FIELD}{drawn}",
            r.at.to_bits() as i64,
            r.lean.to_bits() as i64,
            r.length
        )
    };
    let list = |of: &[Rule]| of.iter().map(rule).collect::<Vec<_>>().join("\u{1e}");
    [list(&g.across), list(&g.down)].join(PART)
}

fn read_grid(grid: &str) -> Option<Grid> {
    let rule = |r: &str| {
        let f: Vec<&str> = r.split(FIELD).collect();
        let [at, lean, length, drawn] = f[..] else {
            return None;
        };
        let of = |bits: &str| Some(f64::from_bits(bits.parse::<i64>().ok()? as u64));
        let drawn: Vec<bool> = drawn.bytes().map(|b| b == b'1').collect();
        Some(Rule {
            at: of(at)?,
            lean: of(lean)?,
            length: length.parse().ok().filter(|n| *n > 0)?,
            drawn: drawn.try_into().ok()?,
        })
    };
    let list = |of: &str| match of {
        "" => Some(Vec::new()),
        of => of.split(ROW).map(rule).collect(),
    };
    let (across, down) = grid.split_once(PART)?;
    Some(Grid {
        across: list(across)?,
        down: list(down)?,
    })
}

/// From the rows as recognised (what is crossed out marked) to the text: `order` "1" to put them in order, `grid` the
/// ruled lines ("" none looked for) and `scale` the bits of the scale they were measured at. The parts of the answer:
/// "1" when the order changed; all rows; the cell of each block ("block,entry,column;"); then for what the writer left,
/// for all of it, and for it without the doubtful characters: the rows, the text, what was left out; the doubtful words.
/// The last but one is only "-" when nothing is doubtful.
pub fn read(rows: &str, order: bool, grid: &str, scale: &str) -> Option<String> {
    let split = marks::without_rules(&marks::split(&read_rows(rows)?));
    let mut cells = String::new();
    let mut ordered = None;
    if !grid.is_empty() {
        let scale = f64::from_bits(scale.parse::<i64>().ok()? as u64);
        if let Some(c) = read_grid(grid)?.order(&split, scale) {
            for (block, (entry, column)) in &c.cells {
                let _ = write!(cells, "{block},{entry},{column};");
            }
            ordered = Some(c.rows);
        }
    }
    if ordered.is_none() && order {
        ordered = order::order(&split);
    }
    let reordered = if ordered.is_some() { "1" } else { "" };
    let all = ordered.unwrap_or(split);
    let text = |rows: &[Row]| lines::join(&lines::blocks(rows));
    let words = |w: &[String]| w.join("\u{1f}");
    let kept = |rows: &[Row]| {
        let k = marks::apply(rows);
        [write_rows(&k.rows), text(&k.rows), words(&k.removed)].join(PART)
    };
    let less = marks::with_maybe(&all).map_or("-".to_string(), |r| kept(&r));
    let parts = [
        reordered.to_string(),
        write_rows(&all),
        cells,
        kept(&all),
        text(&all),
        words(&marks::maybe(&all)),
        less,
    ];
    Some(parts.join(PART))
}

/// `order::cells`, a line for each row of the table; "-" none.
pub fn cells(rows: &str) -> Option<String> {
    let rows = order::cells(&read_rows(rows)?);
    let line = |r: Vec<String>| r.join("\u{1f}");
    Some(rows.map_or("-".to_string(), |r| {
        r.into_iter().map(line).collect::<Vec<_>>().join("\u{1e}")
    }))
}
