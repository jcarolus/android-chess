use chess_core::{GameState, Position, Variant};

const TWO: &str = "8/7B/5Q2/6p1/6k1/8/5K2/8 w - - 0 1";
const ONE: &str = "7k/8/5KQ1/8/8/8/8/8 w - - 0 1";

fn position(fen: &str) -> Position {
    Position::from_fen(Variant::Standard, fen).unwrap()
}

#[test]
fn proves_every_defense_without_a_recorded_solution_and_preserves_position() {
    let p = position(TWO);
    assert!(p.is_mate_in_two());
    assert_eq!(p.fen(), TWO);
    // Qh8 is a quiet key; Black has several replies, not a single forced line.
    let mut after_key = p.clone();
    after_key.apply("f6h8").unwrap();
    assert!(after_key.legal_moves().len() > 1);
    for reply in after_key.legal_moves() {
        let mut after_reply = after_key.clone();
        after_reply.apply(reply.as_str()).unwrap();
        assert!(after_reply.legal_moves().into_iter().any(|m| {
            let mut end = after_reply.clone();
            end.apply(m.as_str()).unwrap();
            end.game_state() == GameState::Mate
        }));
    }
}

#[test]
fn supports_black_to_move_and_chess960() {
    // Rank-reflected and colour-swapped version of TWO.
    let black = "8/5k2/8/6K1/6P1/5q2/7b/8 b - - 0 1";
    for variant in [Variant::Standard, Variant::Chess960] {
        for fen in [TWO, black] {
            assert!(Position::from_fen(variant, fen).unwrap().is_mate_in_two());
        }
    }
}

#[test]
fn excludes_mate_in_one_even_if_there_are_slower_winning_moves() {
    assert!(!position(ONE).is_mate_in_two());
}

#[test]
fn rejects_unforced_mates_and_longer_mates() {
    for fen in [
        "rnbqkbnr/pppppppp/8/8/8/8/PPPPPPPP/RNBQKBNR w KQkq - 0 1",
        "k7/8/8/8/8/8/4R3/4K3 w - - 0 1",
        // The weak side to move cannot force mate.
        "7k/8/5KQ1/8/8/8/8/8 b - - 0 1",
    ] {
        assert!(!position(fen).is_mate_in_two(), "{fen}");
    }
}

#[test]
fn rejects_terminal_and_drawn_positions() {
    for fen in [
        "7k/6Q1/5K2/8/8/8/8/8 b - - 0 1",       // checkmate
        "7k/5K2/6Q1/8/8/8/8/8 b - - 0 1",       // stalemate
        "7k/8/8/8/8/8/8/K7 w - - 0 1",          // material draw
        "8/7B/5Q2/6p1/6k1/8/5K2/8 w - - 100 1", // fifty-move draw
        // The quiet key reaches the fifty-move draw before mate can be forced.
        "8/7B/5Q2/6p1/6k1/8/5K2/8 w - - 99 1",
    ] {
        assert!(!position(fen).is_mate_in_two(), "{fen}");
    }
}

#[test]
fn rejects_variants_without_orthodox_checkmate_rules() {
    for variant in [Variant::Duck, Variant::KingOfTheHill] {
        assert!(!Position::from_fen(variant, TWO).unwrap().is_mate_in_two());
    }
}

#[test]
fn a_legal_recorded_mate_in_two_does_not_prove_a_forced_mate() {
    let p = position("r1bqkbnr/pppp1ppp/2n5/4p3/2B1P3/8/PPPP1PPP/RNBQK1NR w KQkq - 2 3");
    let mut cooperative = p.clone();
    for m in ["d1h5", "g8f6", "h5f7"] {
        cooperative.apply(m).unwrap();
    }
    assert_eq!(cooperative.game_state(), GameState::Mate);
    assert!(!p.is_mate_in_two());
}
