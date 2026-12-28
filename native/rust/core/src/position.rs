use std::fmt;
mod san;

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Variant {
    Standard,
    Chess960,
    Duck,
    KingOfTheHill,
}
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct Error(pub String);
impl fmt::Display for Error {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        f.write_str(&self.0)
    }
}
impl std::error::Error for Error {}
pub(crate) fn invalid(s: &str) -> Error {
    Error(s.into())
}
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct CoordinateMove(String);
impl CoordinateMove {
    pub fn parse(s: &str) -> Result<Self, Error> {
        let (piece, duck) = match s.split_once('@') {
            Some((piece, duck)) => (piece, Some(duck)),
            None => (s, None),
        };
        let b = piece.as_bytes();
        if !piece.is_ascii() || !(b.len() == 4 || b.len() == 5) {
            return Err(invalid("Invalid coordinate move"));
        }
        square(&piece[..2])?;
        square(&piece[2..4])?;
        if b.len() == 5 && !b"qrbn".contains(&b[4]) {
            return Err(invalid("Invalid promotion"));
        }
        if let Some(duck) = duck {
            square(duck)?;
        }
        Ok(Self(s.into()))
    }
    pub fn as_str(&self) -> &str {
        &self.0
    }
}
impl fmt::Display for CoordinateMove {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        f.write_str(&self.0)
    }
}
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum GameState {
    Play,
    Check,
    Mate,
    Stalemate,
    DrawMaterial,
    DrawFiftyMove,
    DrawRepetition,
    HillWin,
    /// Duck chess: the side to move has no moves, which wins for that side.
    DuckStalemateWin,
}
pub(crate) const VALUES: [i32; 6] = [100, 320, 340, 500, 900, 50000];
pub(crate) const PAWN: usize = 0;
pub(crate) const KNIGHT: usize = 1;
pub(crate) const BISHOP: usize = 2;
pub(crate) const ROOK: usize = 3;
pub(crate) const QUEEN: usize = 4;
pub(crate) const KING: usize = 5;
pub(crate) const WHITE: usize = 1;
pub(crate) const WHITE_SQUARES: u64 = 0x55AA55AA55AA55AA;
const fn leaper<const N: usize>(deltas: [(i32, i32); N]) -> [u64; 64] {
    let mut table = [0u64; 64];
    let mut s = 0;
    while s < 64 {
        let mut i = 0;
        while i < N {
            let r = s as i32 / 8 + deltas[i].0;
            let c = s as i32 % 8 + deltas[i].1;
            if r >= 0 && r < 8 && c >= 0 && c < 8 {
                table[s] |= 1u64 << (r * 8 + c);
            }
            i += 1;
        }
        s += 1;
    }
    table
}
const KNIGHT_MOVES: [u64; 64] = leaper([
    (-2, -1),
    (-2, 1),
    (-1, -2),
    (-1, 2),
    (1, -2),
    (1, 2),
    (2, -1),
    (2, 1),
]);
const KING_MOVES: [u64; 64] = leaper([
    (-1, -1),
    (-1, 1),
    (1, -1),
    (1, 1),
    (-1, 0),
    (1, 0),
    (0, -1),
    (0, 1),
]);
/// Indexed by the capturing side: white (1) captures towards lower squares.
const PAWN_ATTACKS: [[u64; 64]; 2] = [leaper([(1, -1), (1, 1)]), leaper([(-1, -1), (-1, 1)])];
/// Slider directions: the four diagonals first, then the four straights.
const DIRECTIONS: [(i32, i32); 8] = [
    (-1, -1),
    (-1, 1),
    (1, -1),
    (1, 1),
    (-1, 0),
    (1, 0),
    (0, -1),
    (0, 1),
];
/// Whether the square index grows along the direction.
const ASCENDING: [bool; 8] = [false, false, true, true, false, true, false, true];
/// Every square from `s` outwards along each direction, ignoring blockers.
const RAYS: [[u64; 64]; 8] = {
    let mut rays = [[0u64; 64]; 8];
    let mut d = 0;
    while d < 8 {
        let mut s = 0;
        while s < 64 {
            let mut r = s as i32 / 8 + DIRECTIONS[d].0;
            let mut c = s as i32 % 8 + DIRECTIONS[d].1;
            while r >= 0 && r < 8 && c >= 0 && c < 8 {
                rays[d][s] |= 1u64 << (r * 8 + c);
                r += DIRECTIONS[d].0;
                c += DIRECTIONS[d].1;
            }
            s += 1;
        }
        d += 1;
    }
    rays
};
/// Zobrist keys: one per colour, piece and square, then the four castling rights
/// (`[black, white]` × `[queenside, kingside]`), the eight en-passant files and
/// White to move. Fixed SplitMix64 output, so keys are stable across builds and
/// match the opening database generated from them.
const ZOBRIST: [u64; 781] = {
    let mut keys = [0u64; 781];
    let mut state = 0x9e37_79b9_7f4a_7c15u64;
    let mut i = 0;
    while i < keys.len() {
        state = state.wrapping_add(0x9e37_79b9_7f4a_7c15);
        keys[i] = mix_key(state);
        i += 1;
    }
    keys
};
const fn mix_key(mut key: u64) -> u64 {
    key = (key ^ (key >> 30)).wrapping_mul(0xbf58_476d_1ce4_e5b9);
    key = (key ^ (key >> 27)).wrapping_mul(0x94d0_49bb_1331_11eb);
    key ^ (key >> 31)
}
fn piece_key(t: usize, p: usize, s: usize) -> u64 {
    ZOBRIST[(t * 6 + p) * 64 + s]
}
const CASTLING_KEYS: usize = 768;
const EP_KEYS: usize = 772;
const WHITE_KEY: usize = 780;
/// Squares a slider on `s` reaches along the given directions: each ray up to
/// and including the first occupied square.
fn slide(directions: std::ops::Range<usize>, occupied: u64, s: usize) -> u64 {
    let mut result = 0;
    for d in directions {
        let ray = RAYS[d][s];
        let blockers = ray & occupied;
        result |= if blockers == 0 {
            ray
        } else {
            let first = if ASCENDING[d] {
                blockers.trailing_zeros()
            } else {
                63 - blockers.leading_zeros()
            };
            ray & !RAYS[d][first as usize]
        };
    }
    result
}
pub(crate) fn between(from: usize, to: usize) -> u64 {
    let row = to as i32 / 8 - from as i32 / 8;
    let file = to as i32 % 8 - from as i32 % 8;
    if row != 0 && file != 0 && row.abs() != file.abs() {
        return 0;
    }
    let step = 8 * row.signum() + file.signum();
    let mut mask = 0;
    for offset in 1..row.abs().max(file.abs()) {
        mask |= bit((from as i32 + offset * step) as usize);
    }
    mask
}

pub(crate) fn bit(s: usize) -> u64 {
    1u64 << s
}
pub(crate) fn squares(mut b: u64) -> impl Iterator<Item = usize> {
    std::iter::from_fn(move || {
        if b == 0 {
            None
        } else {
            let s = if b >> 32 != 0 {
                32 + (b >> 32).trailing_zeros() as usize
            } else {
                b.trailing_zeros() as usize
            };
            b &= !bit(s);
            Some(s)
        }
    })
}
pub(crate) fn name(s: usize) -> String {
    format!(
        "{}{}",
        (b'a' + (s % 8) as u8) as char,
        (b'8' - (s / 8) as u8) as char
    )
}
pub(crate) fn square(s: &str) -> Result<usize, Error> {
    let b = s.as_bytes();
    if b.len() != 2 || !(b'a'..=b'h').contains(&b[0]) || !(b'1'..=b'8').contains(&b[1]) {
        return Err(invalid("Invalid square"));
    }
    Ok((b'8' - b[1]) as usize * 8 + (b[0] - b'a') as usize)
}
pub(crate) fn distance(a: usize, b: usize) -> i32 {
    (a / 8).abs_diff(b / 8) as i32 + (a % 8).abs_diff(b % 8) as i32
}
/// The file of the outermost rook along `squares` (walked from the king outward).
/// Later matches overwrite earlier ones, so the
/// result is whichever rook sits closest to the board edge.
fn outermost_rook_file(rooks: u64, squares: impl Iterator<Item = usize>) -> Option<usize> {
    let mut found = None;
    for s in squares {
        if rooks & bit(s) != 0 {
            found = Some(s % 8);
        }
    }
    found
}
pub(crate) fn advance(t: usize, s: usize) -> i32 {
    if t == WHITE {
        7 - (s / 8) as i32
    } else {
        (s / 8) as i32
    }
}
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub(crate) struct Move {
    pub from: usize,
    pub to: usize,
    pub promotion: Option<usize>,
    pub capture: bool,
    pub ep: bool,
    pub castle: bool,
    pub double: bool,
    pub check: bool,
    pub duck: Option<usize>,
}
impl Move {
    fn new(from: usize, to: usize) -> Self {
        Self {
            from,
            to,
            promotion: None,
            capture: false,
            ep: false,
            castle: false,
            double: false,
            check: false,
            duck: None,
        }
    }
    pub fn coordinate(self) -> CoordinateMove {
        CoordinateMove(format!(
            "{}{}{}{}",
            name(self.from),
            name(self.to),
            self.promotion
                .map(|p| (b"pnbrqk"[p] as char).to_string())
                .unwrap_or_default(),
            self.duck
                .map(|s| format!("@{}", name(s)))
                .unwrap_or_default()
        ))
    }

    pub(crate) fn same_piece_move(self, other: Self) -> bool {
        self.from == other.from
            && self.to == other.to
            && self.promotion == other.promotion
            && self.castle == other.castle
    }
}
#[derive(Clone, PartialEq, Eq)]
pub(crate) struct Repetition {
    pub(crate) key: u64,
    pieces: [[u64; 6]; 2],
    turn: usize,
    rights: [u8; 2],
    ep: Option<usize>,
}
#[derive(Clone)]
pub struct Position {
    pub(crate) pieces: [[u64; 6]; 2],
    pub(crate) turn: usize,
    pub(crate) castling: [u8; 2],
    /// Original rook file per colour, `[queenside, kingside]`; fixed for the game.
    pub(crate) rook_file: [[usize; 2]; 2],
    pub(crate) variant: Variant,
    pub(crate) duck: Option<usize>,
    ep: Option<usize>,
    halfmove: u32,
    pub(crate) ply: usize,
    history: Vec<String>,
    previous: Vec<Repetition>,
    pub(crate) last_check: bool,
    /// Zobrist key of everything but the duck; see `hash_key`.
    key: u64,
}
impl Position {
    pub fn from_fen(variant: Variant, fen: &str) -> Result<Self, Error> {
        let fields: Vec<_> = fen.split_whitespace().collect();
        if fields.len() != 6 || !fen.is_ascii() {
            return Err(invalid("Expected six-field Standard FEN"));
        }
        let mut p = Self {
            pieces: [[0; 6]; 2],
            turn: 1,
            castling: [0; 2],
            rook_file: [[0, 7], [0, 7]],
            variant,
            duck: None,
            ep: None,
            halfmove: 0,
            ply: 0,
            history: vec![],
            previous: vec![],
            last_check: false,
            key: 0,
        };
        let ranks: Vec<_> = fields[0].split('/').collect();
        if ranks.len() != 8 {
            return Err(invalid("Expected eight ranks"));
        }
        for (r, rank) in ranks.iter().enumerate() {
            let mut c = 0;
            for b in rank.bytes() {
                if (b'1'..=b'8').contains(&b) {
                    c += (b - b'0') as usize;
                } else if b == b'$' && variant == Variant::Duck && p.duck.is_none() && c < 8 {
                    p.duck = Some(r * 8 + c);
                    c += 1;
                } else {
                    let piece = b"pnbrqk"
                        .iter()
                        .position(|v| *v == b.to_ascii_lowercase())
                        .ok_or_else(|| invalid("Invalid piece"))?;
                    if c >= 8 {
                        return Err(invalid("Rank overflow"));
                    }
                    p.pieces[usize::from(b.is_ascii_uppercase())][piece] |= bit(r * 8 + c);
                    c += 1;
                }
            }
            if c != 8 {
                return Err(invalid("Invalid rank width"));
            }
        }
        p.turn = match fields[1] {
            "w" => 1,
            "b" => 0,
            _ => return Err(invalid("Invalid side to move")),
        };
        if fields[2] != "-"
            && (!fields[2].bytes().all(|b| {
                b"KQkq".contains(&b)
                    || variant == Variant::Chess960
                        && (b'A'..=b'H').contains(&b.to_ascii_uppercase())
            }) || fields[2]
                .bytes()
                .any(|b| fields[2].bytes().filter(|v| *v == b).count() != 1))
        {
            return Err(invalid("Invalid castling rights"));
        }
        for t in 0..2 {
            if (p.pieces[t][KING].count_ones() != 1
                && !(variant == Variant::Duck && p.pieces[t][KING] == 0))
                || p.pieces[t][PAWN] & 0xff000000000000ff != 0
                || p.pieces[t][PAWN].count_ones() > 8
            {
                return Err(invalid("Invalid kings or pawns"));
            }
        }
        if p.pieces.iter().all(|p| p[KING] == 0) {
            return Err(invalid("Both kings are missing"));
        }
        for t in 0..2 {
            let long = fields[2].contains(if t == 1 { 'Q' } else { 'q' });
            let short = fields[2].contains(if t == 1 { 'K' } else { 'k' });
            let base = if t == 1 { 56 } else { 0 };
            if variant != Variant::Chess960 {
                if (long || short) && p.pieces[t][KING] != bit(base + 4) {
                    return Err(invalid("Non-Standard castling king"));
                }
                if long && p.pieces[t][ROOK] & bit(base) == 0
                    || short && p.pieces[t][ROOK] & bit(base + 7) == 0
                {
                    return Err(invalid("Missing castling rook"));
                }
                p.castling[t] = u8::from(!long)
                    | (u8::from(!short) << 1)
                    | (if !long && !short { 4 } else { 0 });
            } else {
                let king = p.king(t);
                let mut claimed = [false; 2];
                let mut lost = 3u8;
                for right in fields[2]
                    .bytes()
                    .filter(|b| b.is_ascii_uppercase() == (t == WHITE))
                {
                    if right == b'-' {
                        continue;
                    }
                    let lower = right.to_ascii_lowercase();
                    let explicit = (b'a'..=b'h').contains(&lower);
                    let side = usize::from(if explicit {
                        usize::from(lower - b'a') > king % 8
                    } else {
                        lower == b'k'
                    });
                    if claimed[side] {
                        return Err(invalid("Multiple castling rooks on one side"));
                    }
                    claimed[side] = true;
                    let file = if explicit {
                        let file = usize::from(lower - b'a');
                        if king / 8 != base / 8
                            || file == king % 8
                            || p.pieces[t][ROOK] & bit(base + file) == 0
                        {
                            return Err(invalid("Invalid castling rook file"));
                        }
                        Some(file)
                    } else if king / 8 != base / 8 {
                        None
                    } else if side == 0 {
                        outermost_rook_file(p.pieces[t][ROOK], (base..king).rev())
                    } else {
                        outermost_rook_file(p.pieces[t][ROOK], king + 1..=base + 7)
                    };
                    if let Some(file) = file {
                        p.rook_file[t][side] = file;
                        lost &= !(1 << side);
                    }
                }
                p.castling[t] = lost | (if lost & 3 == 3 { 4 } else { 0 });
            }
        }
        p.ep = if fields[3] == "-" {
            None
        } else {
            Some(square(fields[3])?)
        };
        if let Some(ep) = p.ep {
            let expected = if p.turn == 1 { 2 } else { 5 };
            if ep / 8 != expected {
                return Err(invalid("Invalid en-passant rank"));
            }
            let pawn = if p.turn == 1 { ep + 8 } else { ep - 8 };
            if (p.own(0) | p.own(1)) & bit(ep) != 0 || p.pieces[p.turn ^ 1][PAWN] & bit(pawn) == 0 {
                return Err(invalid("Invalid en-passant square"));
            }
        }
        p.halfmove = fields[4]
            .parse()
            .map_err(|_| invalid("Invalid halfmove clock"))?;
        let full: u32 = fields[5]
            .parse()
            .map_err(|_| invalid("Invalid fullmove number"))?;
        if full == 0 || full > 1_000_000 || p.halfmove > 1_000_000 {
            return Err(invalid("Invalid move counters"));
        }
        p.ply = 2 * (full as usize - 1) + usize::from(p.turn == 0);
        if variant != Variant::Duck && p.attacked(p.turn ^ 1, p.king(p.turn ^ 1)) {
            return Err(invalid("Side not to move is in check"));
        }
        p.last_check = p.in_check();
        p.key = p.computed_key();
        Ok(p)
    }
    /// Zobrist key of the pieces, side to move, castling rook identities and a capturable
    /// en-passant square. The duck square is left out, so a Duck position keys the
    /// same as its pieces alone.
    pub fn hash_key(&self) -> u64 {
        self.key
    }
    /// Variant and original castling rook files are fixed for one search.
    pub(crate) fn search_key(&self) -> u64 {
        self.search_key_with_duck(self.duck)
    }
    fn search_key_with_duck(&self, duck: Option<usize>) -> u64 {
        let duck = duck.map_or(0, |square| square as u64 + 1);
        let queen_phase = self.plies_until_queen_mobility() as u64;
        let castling = u16::from_le_bytes(self.castling) as u64;
        let state = self.halfmove as u64 | (castling << 32) | (queen_phase << 48) | (duck << 52);
        self.key ^ mix_key(state)
    }
    pub(crate) fn duckless_search_key(&self) -> u64 {
        debug_assert_eq!(self.variant, Variant::Duck);
        self.search_key_with_duck(None) ^ 0xe3b1_07de_b326_a8c9
    }
    /// The key built from scratch; `make_unrecorded` keeps `key` equal to it.
    fn computed_key(&self) -> u64 {
        let mut key = self.castling_key() ^ self.ep_key();
        for t in 0..2 {
            for p in 0..6 {
                for s in squares(self.pieces[t][p]) {
                    key ^= piece_key(t, p, s);
                }
            }
        }
        if self.turn == WHITE {
            key ^= ZOBRIST[WHITE_KEY];
        }
        key
    }
    fn castling_key(&self) -> u64 {
        let rights = self.rights();
        let mut key = 0;
        for t in 0..2 {
            for side in 0..2 {
                if rights[t] & (1 << side) != 0 {
                    key ^= ZOBRIST[CASTLING_KEYS + t * 2 + side];
                    if self.variant == Variant::Chess960 && self.rook_file[t][side] != side * 7 {
                        key ^=
                            mix_key(0x9600 + ((t * 2 + side) * 8 + self.rook_file[t][side]) as u64);
                    }
                }
            }
        }
        key
    }
    /// The en-passant file counts only when a pawn of the side to move stands
    /// ready to capture, so a double step nobody can take keys the same as any
    /// other route to the position. Pins are ignored: checking them would mean
    /// playing the capture.
    fn ep_key(&self) -> u64 {
        match self.ep {
            Some(ep) if PAWN_ATTACKS[self.turn ^ 1][ep] & self.pieces[self.turn][PAWN] != 0 => {
                ZOBRIST[EP_KEYS + ep % 8]
            }
            _ => 0,
        }
    }
    pub fn history(&self) -> &[String] {
        &self.history
    }
    pub fn white_to_move(&self) -> bool {
        self.turn == 1
    }
    pub(crate) fn own(&self, t: usize) -> u64 {
        self.pieces[t].iter().fold(0, |a, b| a | b)
    }
    pub(crate) fn occupied(&self) -> u64 {
        self.own(0) | self.own(1) | self.duck.map(bit).unwrap_or(0)
    }
    pub(crate) fn king(&self, t: usize) -> usize {
        self.pieces[t][KING].trailing_zeros() as usize
    }
    pub(crate) fn piece(&self, t: usize, s: usize) -> Option<usize> {
        (0..6).find(|&p| self.pieces[t][p] & bit(s) != 0)
    }
    pub(crate) fn material(&self, t: usize) -> i32 {
        (0..KING)
            .map(|p| self.pieces[t][p].count_ones() as i32 * VALUES[p])
            .sum()
    }
    pub(crate) fn range(&self, p: usize, t: usize, s: usize) -> u64 {
        self.range_with(p, t, s, self.occupied())
    }
    /// `range` for callers that already hold `self.occupied()`.
    pub(crate) fn range_with(&self, p: usize, t: usize, s: usize, occupied: u64) -> u64 {
        if s >= 64 {
            return 0;
        }
        match p {
            PAWN => PAWN_ATTACKS[t][s],
            KNIGHT => KNIGHT_MOVES[s],
            KING => KING_MOVES[s],
            BISHOP => slide(0..4, occupied, s),
            ROOK => slide(4..8, occupied, s),
            _ => slide(0..8, occupied, s),
        }
    }
    pub(crate) fn mobility_with(&self, p: usize, t: usize, s: usize, occupied: u64) -> u64 {
        self.range_with(p, t, s, occupied) & !(self.own(t) | self.duck.map(bit).unwrap_or(0))
    }
    pub(crate) fn attacked(&self, t: usize, s: usize) -> bool {
        if s >= 64 {
            return false;
        }
        // Looking outward from `s` finds the same attackers as expanding each
        // enemy piece: knight, king and slider reach is symmetric, and an enemy
        // pawn attacks `s` exactly when it stands where a pawn of `t` on `s`
        // would capture.
        let occupied = self.occupied();
        (0..6).any(|p| self.pieces[t ^ 1][p] & self.range_with(p, t, s, occupied) != 0)
    }
    /// Interposition squares for each capture of this king with the duck lifted.
    pub(crate) fn king_capture_paths(&self, side: usize) -> impl Iterator<Item = u64> + '_ {
        debug_assert_eq!(self.variant, Variant::Duck);
        let king = self.king(side);
        let occupied = self.own(0) | self.own(1);
        self.pieces[side ^ 1]
            .into_iter()
            .enumerate()
            .flat_map(move |(piece, enemies)| {
                let attackers = enemies & self.range_with(piece, side, king, occupied);
                squares(attackers).map(move |attacker| {
                    if matches!(piece, BISHOP | ROOK | QUEEN) {
                        between(king, attacker)
                    } else {
                        0
                    }
                })
            })
    }
    pub fn in_check(&self) -> bool {
        self.variant != Variant::Duck && self.attacked(self.turn, self.king(self.turn))
    }
    pub(crate) fn pseudo_moves(&self) -> Vec<Move> {
        // Positions rarely have more than 64 pseudo-legal moves, so one
        // allocation covers a node.
        let mut moves = Vec::with_capacity(64);
        let t = self.turn;
        let occ = self.occupied();
        for piece in [KNIGHT, BISHOP, PAWN, ROOK, QUEEN, KING] {
            if piece == PAWN {
                let step = if t == 1 { -8i32 } else { 8 };
                // Pawn groups and destination order match the native move generator.
                for group in 0..4 {
                    let group_start = moves.len();
                    for from in squares(self.pieces[t][PAWN]) {
                        let delta = match group {
                            0 => step,
                            1 => step * 2,
                            2 => {
                                if t == 1 {
                                    -9
                                } else {
                                    9
                                }
                            }
                            _ => {
                                if t == 1 {
                                    -7
                                } else {
                                    7
                                }
                            }
                        };
                        let to = from as i32 + delta;
                        if !(0..64).contains(&to) {
                            continue;
                        }
                        let to = to as usize;
                        let mut m = Move::new(from, to);
                        if group < 2 {
                            if occ & bit(to) != 0 {
                                continue;
                            }
                            if group == 1
                                && (advance(t, from) != 1
                                    || occ & bit((from as i32 + step) as usize) != 0)
                            {
                                continue;
                            }
                            m.double = group == 1;
                        } else {
                            if (from % 8).abs_diff(to % 8) != 1
                                || self.duck == Some(to)
                                || (self.own(t ^ 1) & bit(to) == 0 && self.ep != Some(to))
                            {
                                continue;
                            }
                            m.capture = true;
                            m.ep = self.ep == Some(to);
                        }
                        if advance(t, to) == 7 {
                            for promo in [QUEEN, ROOK, BISHOP, KNIGHT] {
                                let mut promotion = m;
                                promotion.promotion = Some(promo);
                                moves.push(promotion);
                            }
                        } else {
                            moves.push(m);
                        }
                    }
                    moves[group_start..].sort_by_key(|m| (m.to + 32) % 64);
                }
            } else {
                for from in squares(self.pieces[t][piece]) {
                    for to in squares(self.mobility_with(piece, t, from, occ)) {
                        if self.variant != Variant::Duck && self.pieces[t ^ 1][KING] & bit(to) != 0
                        {
                            break;
                        }
                        let mut m = Move::new(from, to);
                        m.capture = self.own(t ^ 1) & bit(to) != 0;
                        moves.push(m);
                    }
                }
                if piece == KING
                    && (self.variant == Variant::Duck || !self.attacked(t, self.king(t)))
                {
                    let base = if t == 1 { 56 } else { 0 };
                    let king = self.king(t);
                    for (mask, short) in [(6u8, true), (5u8, false)] {
                        if self.castling[t] & mask != 0 {
                            continue;
                        }
                        let target_file = self.rook_file[t][usize::from(short)];
                        let (to, rook_to) = if short {
                            (base + 6, base + 5)
                        } else {
                            (base + 2, base + 3)
                        };
                        let rook = base + target_file;
                        if king / 8 != base / 8 || self.pieces[t][ROOK] & bit(rook) == 0 {
                            continue;
                        }
                        // Every square either piece passes over or lands on must be
                        // vacant apart from the castling king and rook themselves.
                        // Only non-Duck variants restrict the king's attacked squares.
                        let span = |a: usize, b: usize| a.min(b)..=a.max(b);
                        let others = occ & !bit(king) & !bit(rook);
                        let vacant = span(king, to)
                            .chain(span(rook, rook_to))
                            .all(|s| others & bit(s) == 0);
                        if vacant
                            && (self.variant == Variant::Duck
                                || span(king, to).all(|s| !self.attacked(t, s)))
                        {
                            let mut m = Move::new(king, to);
                            m.castle = true;
                            moves.push(m);
                        }
                    }
                }
            }
        }
        moves
    }
    pub(crate) fn legal_internal(&self) -> Vec<Move> {
        let mut moves = self.pseudo_moves();
        if self.variant == Variant::Duck {
            return moves;
        }
        let mut i = 0;
        while i < moves.len() {
            let next = self.make_unrecorded(moves[i]);
            if next.attacked(self.turn, next.king(self.turn)) {
                moves.swap_remove(i);
            } else {
                moves[i].check = next.in_check();
                i += 1;
            }
        }
        moves
    }
    pub fn legal_moves(&self) -> Vec<CoordinateMove> {
        if self.variant == Variant::KingOfTheHill
            && !matches!(self.game_state(), GameState::Play | GameState::Check)
        {
            return vec![];
        }
        if self.variant == Variant::Duck {
            if self.game_state() != GameState::Play {
                return vec![];
            }
            let mut turns = Vec::new();
            for m in self.legal_internal() {
                let next = self.make(m);
                if next.ends_before_duck() {
                    turns.push(self.external(self.turn, m));
                } else {
                    for duck in 0..64 {
                        if next.occupied() & bit(duck) == 0 {
                            let mut turn = m;
                            turn.duck = Some(duck);
                            turns.push(self.external(self.turn, turn));
                        }
                    }
                }
            }
            return turns;
        }
        self.legal_internal()
            .into_iter()
            .map(|m| self.external(self.turn, m))
            .collect()
    }
    pub fn apply(&mut self, coordinate: &str) -> Result<(), Error> {
        self.apply_input(coordinate, false).map(|_| ())
    }
    /// Board UI preview of a Duck piece move. Complete turns still use `apply`, which
    /// rejects missing placements; a preview must never enter recorded search history.
    pub fn preview_piece(&self, coordinate: &str) -> Result<Self, Error> {
        if self.variant != Variant::Duck || coordinate.contains('@') {
            return Err(invalid("Expected a Duck piece move"));
        }
        if self.game_state() != GameState::Play {
            return Err(invalid("Game has ended"));
        }
        let m = self
            .legal_internal()
            .into_iter()
            .find(|m| self.external(self.turn, *m).as_str() == coordinate)
            .ok_or_else(|| invalid("Illegal move"))?;
        Ok(self.make(m))
    }
    /// A pending trailing piece move is validated but leaves this owned position unchanged.
    pub(crate) fn apply_input(
        &mut self,
        coordinate: &str,
        omit_pending: bool,
    ) -> Result<bool, Error> {
        self.check_turn_available()?;
        let coordinate = CoordinateMove::parse(coordinate)?;
        let (piece, duck) = coordinate
            .as_str()
            .split_once('@')
            .map(|(p, d)| (p, Some(d)))
            .unwrap_or((coordinate.as_str(), None));
        if duck.is_some() && self.variant != Variant::Duck {
            return Err(invalid("Duck placement in another variant"));
        }
        let m = self
            .legal_internal()
            .into_iter()
            .find(|m| self.external(self.turn, *m).as_str() == piece)
            .ok_or_else(|| invalid("Illegal move"))?;
        self.apply_resolved(m, duck.map(square).transpose()?, omit_pending)
    }

    fn check_turn_available(&self) -> Result<(), Error> {
        if self.variant == Variant::KingOfTheHill
            && !matches!(self.game_state(), GameState::Play | GameState::Check)
            || self.variant == Variant::Duck && self.game_state() != GameState::Play
        {
            return Err(invalid("Game has ended"));
        }
        Ok(())
    }

    fn apply_resolved(
        &mut self,
        m: Move,
        duck: Option<usize>,
        omit_pending: bool,
    ) -> Result<bool, Error> {
        let mut coordinate = self.external(self.turn, m).0;
        let mut next;
        if self.variant == Variant::Duck {
            // Duck's pending preview can fail, so keep the current position intact.
            next = self.make(m);
            match duck {
                Some(d) => {
                    if next.ends_before_duck() || next.occupied() & bit(d) != 0 {
                        return Err(invalid("Illegal duck placement"));
                    }
                    next.duck = Some(d);
                    coordinate.push('@');
                    coordinate.push_str(&name(d));
                }
                None if !next.ends_before_duck() => {
                    if omit_pending {
                        return Ok(false);
                    }
                    return Err(invalid("Missing duck placement"));
                }
                None => {}
            }
        } else {
            next = self.make_unrecorded(m);
            next.history = std::mem::take(&mut self.history);
            if !self.is_irreversible(m) {
                next.previous = std::mem::take(&mut self.previous);
                next.previous.push(self.repetition());
            }
        }
        next.history.push(coordinate);
        *self = next;
        Ok(true)
    }
    /// The rook's current square for a castle move, found by its tracked file.
    fn castling_rook_square(&self, t: usize, king_from: usize, short: bool) -> usize {
        king_from - king_from % 8 + self.rook_file[t][usize::from(short)]
    }
    /// The coordinate move crossing the Rust boundary: king-to-destination for
    /// Standard, king-to-original-rook for Chess 960 castling (UCI_Chess960
    /// convention); every other move is unchanged. `t` is the move's mover,
    /// which is `self.turn` only when `m` is played directly from `self` (a
    /// later ply, e.g. in a principal variation, has the opposite mover).
    pub(crate) fn external(&self, t: usize, m: Move) -> CoordinateMove {
        if m.castle && self.variant == Variant::Chess960 {
            let short = m.to % 8 == 6;
            let rook = self.castling_rook_square(t, m.from, short);
            CoordinateMove(format!("{}{}", name(m.from), name(rook)))
        } else {
            m.coordinate()
        }
    }
    fn rights(&self) -> [u8; 2] {
        [
            u8::from(self.castling[0] & 5 == 0) | (u8::from(self.castling[0] & 6 == 0) << 1),
            u8::from(self.castling[1] & 5 == 0) | (u8::from(self.castling[1] & 6 == 0) << 1),
        ]
    }
    pub(crate) fn repetition(&self) -> Repetition {
        let pseudo_ep_key = self.ep_key();
        let ep = self.ep.filter(|&to| {
            squares(self.pieces[self.turn][PAWN]).any(|from| {
                if self.range(PAWN, self.turn, from) & bit(to) == 0 {
                    return false;
                }
                let mut m = Move::new(from, to);
                m.capture = true;
                m.ep = true;
                let next = self.make_unrecorded(m);
                !next.attacked(self.turn, next.king(self.turn))
            })
        });
        // Duck placement is intentionally excluded from repetition identity.
        Repetition {
            key: mix_key(self.key ^ pseudo_ep_key ^ ep.map_or(0, |to| ZOBRIST[EP_KEYS + to % 8])),
            pieces: self.pieces,
            turn: self.turn,
            rights: self.rights(),
            ep,
        }
    }
    /// A copy of the board state that leaves out the game history and the
    /// repetition list, so it never allocates.
    pub(crate) fn without_records(&self) -> Self {
        Self {
            pieces: self.pieces,
            turn: self.turn,
            castling: self.castling,
            rook_file: self.rook_file,
            variant: self.variant,
            duck: self.duck,
            ep: self.ep,
            halfmove: self.halfmove,
            ply: self.ply,
            history: Vec::new(),
            previous: Vec::new(),
            last_check: self.last_check,
            key: self.key,
        }
    }
    /// Whether the move resets the repetition list (a pawn move or a capture).
    pub(crate) fn is_irreversible(&self, m: Move) -> bool {
        m.capture || self.piece(self.turn, m.from) == Some(PAWN)
    }
    /// The position after the move, with the game history and the repetition
    /// list carried over. Search uses `make_unrecorded` and tracks repetitions
    /// on its own stack instead.
    pub(crate) fn make(&self, m: Move) -> Self {
        let mut n = self.make_unrecorded(m);
        n.history = self.history.clone();
        if !self.is_irreversible(m) {
            n.previous = self.previous.clone();
            n.previous.push(self.repetition());
        }
        n
    }
    /// The position after the move, without history or repetition list.
    pub(crate) fn make_unrecorded(&self, m: Move) -> Self {
        let mut n = self.without_records();
        let t = self.turn;
        let p = self.piece(t, m.from).unwrap();
        n.key ^= self.castling_key() ^ self.ep_key() ^ ZOBRIST[WHITE_KEY] ^ piece_key(t, p, m.from);
        n.pieces[t][p] &= !bit(m.from);
        if m.capture {
            let back_rank = if t == WHITE { 0 } else { 7 };
            if self.piece(t ^ 1, m.to) == Some(ROOK) && m.to / 8 == back_rank {
                let file = m.to % 8;
                if file == self.rook_file[t ^ 1][0] {
                    n.castling[t ^ 1] |= 1;
                }
                if file == self.rook_file[t ^ 1][1] {
                    n.castling[t ^ 1] |= 2;
                }
            }
            let target = if m.ep {
                if t == 1 {
                    m.to + 8
                } else {
                    m.to - 8
                }
            } else {
                m.to
            };
            if let Some(captured) = self.piece(t ^ 1, target) {
                n.key ^= piece_key(t ^ 1, captured, target);
                // A Duck chess king can be captured, and its castling rights go with it.
                if captured == KING {
                    n.castling[t ^ 1] |= 4;
                }
            }
            for b in &mut n.pieces[t ^ 1] {
                *b &= !bit(target);
            }
        }
        n.pieces[t][m.promotion.unwrap_or(p)] |= bit(m.to);
        n.key ^= piece_key(t, m.promotion.unwrap_or(p), m.to);
        let own_back_rank = if t == WHITE { 7 } else { 0 };
        if p == ROOK && m.from / 8 == own_back_rank {
            let file = m.from % 8;
            if file == self.rook_file[t][0] {
                n.castling[t] |= 1;
            } else if file == self.rook_file[t][1] {
                n.castling[t] |= 2;
            }
        }
        if p == KING {
            n.castling[t] |= 4;
        }
        if m.castle {
            let base = if t == 1 { 56 } else { 0 };
            let short = m.to % 8 == 6;
            let rook_from = self.castling_rook_square(t, m.from, short);
            let rook_to = if short { base + 5 } else { base + 3 };
            n.pieces[t][ROOK] = (n.pieces[t][ROOK] & !bit(rook_from)) | bit(rook_to);
            n.key ^= piece_key(t, ROOK, rook_from) ^ piece_key(t, ROOK, rook_to);
            n.castling[t] |= 8;
        }
        n.ep = if m.double {
            Some((m.from + m.to) / 2)
        } else {
            None
        };
        n.halfmove = if p == PAWN || m.capture {
            0
        } else {
            self.halfmove + 1
        };
        n.ply += 1;
        n.turn ^= 1;
        n.last_check = m.check;
        if m.duck.is_some() {
            n.duck = m.duck;
        }
        n.key ^= n.castling_key() ^ n.ep_key();
        n
    }
    /// The repetition list the search starts from.
    pub(crate) fn repetitions(&self) -> &[Repetition] {
        &self.previous
    }
    /// Fifty-move or threefold-repetition draw, given the positions seen since
    /// the last irreversible move.
    pub(crate) fn drawn_in_search(&self, seen: &[Repetition]) -> bool {
        self.fifty_move_draw() || {
            let current = self.repetition();
            seen.iter().filter(|p| **p == current).count() >= 2
        }
    }
    /// A checkmate delivered on the hundredth half-move still stands.
    fn fifty_move_draw(&self) -> bool {
        self.halfmove >= 100
            && !(self.variant != Variant::Duck
                && self.in_check()
                && self.legal_internal().is_empty())
    }
    /// After a Duck piece move but before the duck is placed: only a captured king ends
    /// the game, as the placement still decides whether the opponent has moves.
    fn ends_before_duck(&self) -> bool {
        !matches!(
            self.game_state(),
            GameState::Play | GameState::DuckStalemateWin
        )
    }
    pub(crate) fn hill_won(&self) -> bool {
        self.variant == Variant::KingOfTheHill
            && self.pieces[self.turn ^ 1][KING] & (bit(27) | bit(28) | bit(35) | bit(36)) != 0
    }

    pub(crate) fn dead_position_by_material(&self) -> bool {
        if !matches!(self.variant, Variant::Standard | Variant::Chess960) {
            return false;
        }
        let mut bishops = 0;
        let mut knights = 0;
        for pieces in &self.pieces {
            if pieces[PAWN] | pieces[ROOK] | pieces[QUEEN] != 0 {
                return false;
            }
            bishops |= pieces[BISHOP];
            knights |= pieces[KNIGHT];
        }
        bishops.count_ones() + knights.count_ones() <= 1
            || knights == 0 && (bishops & WHITE_SQUARES == 0 || bishops & !WHITE_SQUARES == 0)
    }
    pub fn game_state(&self) -> GameState {
        if self.variant == Variant::Duck && self.pieces.iter().any(|p| p[KING] == 0) {
            return GameState::Mate;
        }
        if self.fifty_move_draw() {
            return GameState::DrawFiftyMove;
        }
        let current = self.repetition();
        if self.previous.iter().filter(|p| **p == current).count() >= 2 {
            return GameState::DrawRepetition;
        }
        if self.hill_won() {
            return GameState::HillWin;
        }
        if self.dead_position_by_material() {
            return GameState::DrawMaterial;
        }
        if self.variant == Variant::Duck {
            return if self.pseudo_moves().is_empty() {
                GameState::DuckStalemateWin
            } else {
                GameState::Play
            };
        }
        let check = self.in_check();
        if self.legal_internal().is_empty() {
            if check {
                GameState::Mate
            } else {
                GameState::Stalemate
            }
        } else if check {
            GameState::Check
        } else {
            GameState::Play
        }
    }
    pub fn fen(&self) -> String {
        let mut s = String::new();
        for r in 0..8 {
            let mut empty = 0;
            for c in 0..8 {
                let sq = r * 8 + c;
                let piece = (0..2).find_map(|t| self.piece(t, sq).map(|p| (t, p)));
                if self.duck == Some(sq) {
                    if empty > 0 {
                        s.push(char::from(b'0' + empty));
                        empty = 0;
                    }
                    s.push('$');
                } else if let Some((t, p)) = piece {
                    if empty > 0 {
                        s.push(char::from(b'0' + empty));
                        empty = 0;
                    }
                    let b = b"pnbrqk"[p];
                    s.push(if t == 1 { b.to_ascii_uppercase() } else { b } as char);
                } else {
                    empty += 1;
                }
            }
            if empty > 0 {
                s.push(char::from(b'0' + empty));
            }
            if r < 7 {
                s.push('/');
            }
        }
        s.push_str(if self.turn == 1 { " w " } else { " b " });
        let mut rights = String::new();
        for (t, mask, ch) in [(1, 6, 'K'), (1, 5, 'Q'), (0, 6, 'k'), (0, 5, 'q')] {
            if self.castling[t] & mask == 0 {
                rights.push(if self.variant == Variant::Chess960 {
                    let file = self.rook_file[t][usize::from(mask == 6)];
                    char::from(if t == WHITE { b'A' } else { b'a' } + file as u8)
                } else {
                    ch
                });
            }
        }
        s.push_str(if rights.is_empty() { "-" } else { &rights });
        format!(
            "{} {} {} {}",
            s,
            self.ep.map(name).unwrap_or_else(|| "-".into()),
            self.halfmove,
            self.ply / 2 + 1
        )
    }
    pub fn halfmove_clock(&self) -> u32 {
        self.halfmove
    }
    /// Count of identical positions (same pieces, turn, rights and en-passant
    /// target) seen earlier in this game, per the threefold-repetition rule.
    pub fn repetition_count(&self) -> usize {
        let current = self.repetition();
        self.previous.iter().filter(|p| **p == current).count()
    }
    /// `[white kingside, white queenside, black kingside, black queenside]`.
    pub fn castling_rights(&self) -> [bool; 4] {
        let r = self.rights();
        [r[1] & 2 != 0, r[1] & 1 != 0, r[0] & 2 != 0, r[0] & 1 != 0]
    }
    /// FEN piece character at `square` (uppercase for White), `$` for the duck, or `None` if empty.
    pub fn piece_at(&self, square: &str) -> Result<Option<char>, Error> {
        let s = self::square(square)?;
        if self.duck == Some(s) {
            return Ok(Some('$'));
        }
        for t in 0..2 {
            if let Some(p) = self.piece(t, s) {
                let b = b"pnbrqk"[p];
                return Ok(Some(if t == WHITE {
                    b.to_ascii_uppercase() as char
                } else {
                    b as char
                }));
            }
        }
        Ok(None)
    }
    /// Squares holding a `by_white` piece that attacks `square`.
    pub fn attackers(&self, by_white: bool, square: &str) -> Result<Vec<String>, Error> {
        let target = self::square(square)?;
        let t = usize::from(by_white);
        Ok((0..6)
            .flat_map(|p| {
                squares(self.pieces[t][p])
                    .filter(move |&from| self.range(p, t, from) & bit(target) != 0)
                    .map(name)
            })
            .collect())
    }
    /// Pieces missing from each side relative to the opening set, `[pawn, knight, bishop, rook, queen]`.
    pub fn captured(&self, white: bool) -> [u32; 5] {
        const STARTING: [u32; 5] = [8, 2, 2, 2, 1];
        let t = usize::from(white);
        let mut result = [0u32; 5];
        for (p, count) in result.iter_mut().enumerate() {
            *count = STARTING[p].saturating_sub(self.pieces[t][p].count_ones());
        }
        result
    }
    /// Legal piece moves paired with SAN, sharing one legal-move generation for disambiguation.
    /// Duck placements are omitted, including for piece moves that end the game immediately.
    pub fn legal_piece_moves_with_san(&self) -> Vec<(CoordinateMove, String)> {
        if self.variant == Variant::KingOfTheHill
            && !matches!(self.game_state(), GameState::Play | GameState::Check)
            || self.variant == Variant::Duck && self.game_state() != GameState::Play
        {
            return Vec::new();
        }
        let legal = self.legal_internal();
        legal
            .iter()
            .map(|&m| (self.external(self.turn, m), self.format_san(m, &legal)))
            .collect()
    }

    /// Standard Algebraic Notation for the legal move matching `coordinate`.
    pub fn to_san(&self, coordinate: &str) -> Result<String, Error> {
        if self.variant == Variant::KingOfTheHill
            && !matches!(self.game_state(), GameState::Play | GameState::Check)
        {
            return Err(invalid("Game has ended"));
        }
        let coordinate = CoordinateMove::parse(coordinate)?;
        let (piece_str, duck) = coordinate
            .as_str()
            .split_once('@')
            .map_or((coordinate.as_str(), None), |(p, d)| (p, Some(d)));
        let legal = self.legal_internal();
        let t = self.turn;
        let m = legal
            .iter()
            .copied()
            .find(|m| self.external(t, *m).as_str() == piece_str)
            .ok_or_else(|| invalid("Illegal move"))?;
        let mut san = self.format_san(m, &legal);
        if let Some(d) = duck {
            let d = square(d)?;
            let next = self.make(m);
            if next.occupied() & bit(d) != 0 {
                return Err(invalid("Illegal duck placement"));
            }
            san.push('@');
            san.push_str(&name(d));
        }
        Ok(san)
    }

    fn format_san(&self, m: Move, legal: &[Move]) -> String {
        let t = self.turn;
        let piece = self.piece(t, m.from).unwrap();
        let mut san = String::new();
        if m.castle {
            san.push_str(if m.to % 8 == 6 { "O-O" } else { "O-O-O" });
        } else if piece == PAWN {
            if m.capture {
                san.push((b'a' + (m.from % 8) as u8) as char);
                san.push('x');
            }
            san.push_str(&name(m.to));
            if let Some(promo) = m.promotion {
                san.push('=');
                san.push((b"pnbrqk"[promo]).to_ascii_uppercase() as char);
            }
        } else {
            san.push(b"pnbrqk"[piece].to_ascii_uppercase() as char);
            let others: Vec<_> = legal
                .iter()
                .filter(|other| {
                    other.to == m.to
                        && other.from != m.from
                        && self.piece(t, other.from) == Some(piece)
                })
                .collect();
            if !others.is_empty() {
                let same_file = others.iter().any(|o| o.from % 8 == m.from % 8);
                let same_rank = others.iter().any(|o| o.from / 8 == m.from / 8);
                if !same_file {
                    san.push((b'a' + (m.from % 8) as u8) as char);
                } else if !same_rank {
                    san.push((b'8' - (m.from / 8) as u8) as char);
                } else {
                    san.push_str(&name(m.from));
                }
            }
            if m.capture {
                san.push('x');
            }
            san.push_str(&name(m.to));
        }
        if self.variant != Variant::Duck && m.check {
            san.push(if self.make(m).legal_internal().is_empty() {
                '#'
            } else {
                '+'
            });
        }
        san
    }
}
#[cfg(test)]
mod tests {
    use super::*;

    /// Plays every legal move `depth` plies deep, checking the incremental key at each node.
    fn assert_keys(p: &Position, depth: u8) {
        assert_eq!(p.key, p.computed_key(), "{}", p.fen());
        if depth == 0 {
            return;
        }
        for m in p.legal_internal() {
            let mut m = m;
            if p.variant == Variant::Duck {
                m.duck = (0..64).find(|&s| p.make_unrecorded(m).occupied() & bit(s) == 0);
            }
            assert_keys(&p.make_unrecorded(m), depth - 1);
        }
    }

    #[test]
    fn incremental_key_matches_a_key_built_from_scratch() {
        for (variant, fen) in [
            (
                Variant::Standard,
                "r3k2r/p1ppqpb1/bn2pnp1/3PN3/1p2P3/2N2Q1p/PPPBBPPP/R3K2R w KQkq - 0 1",
            ),
            (
                Variant::Standard,
                "4k3/1P6/8/2pP4/8/8/6p1/R3K2R w KQ c6 0 1",
            ),
            (Variant::Chess960, "4k3/8/8/8/8/8/8/1R2K1R1 w KQ - 0 1"),
            (Variant::Chess960, "4k3/8/8/8/8/8/8/5KR1 w K - 0 1"),
            (Variant::Chess960, "rk4r1/8/8/8/8/8/8/RK4R1 w KQkq - 0 1"),
            (
                Variant::Duck,
                "rnbqkbnr/pppppppp/8/8/8/7$/PPPPPPPP/RNBQKBNR w KQkq - 0 1",
            ),
            (
                Variant::KingOfTheHill,
                "rnbqkbnr/pppppppp/8/8/8/8/PPPPPPPP/RNBQKBNR w KQkq - 0 1",
            ),
        ] {
            assert_keys(&Position::from_fen(variant, fen).unwrap(), 3);
        }
    }
}
