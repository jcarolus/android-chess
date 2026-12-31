use chess_core::{
    search_with_progress, CoordinateMove, GameState, Position, SearchControl, SearchEvent,
    SearchLimit, SearchOptions, SearchRequest, SearchResult, SearchSession, Variant,
};

const WIN: i32 = 100_000;
/// Ra8 is mate; Rb8+ only wins more slowly.
const MATE_IN_ONE: &str = "5k2/1R6/R7/8/8/8/8/6K1 w - - 0 40";
/// Rb7+ mates on the next move, whatever the king does.
const MATE_IN_TWO: &str = "8/4k3/R7/1R6/8/8/8/6K1 w - - 0 40";

fn history(moves: &[&str]) -> Vec<CoordinateMove> {
    moves
        .iter()
        .map(|m| CoordinateMove::parse(m).unwrap())
        .collect()
}

fn request(
    variant: Variant,
    fen: &str,
    moves: &[&str],
    limit: SearchLimit,
    quiescence: bool,
) -> SearchRequest {
    let options = SearchOptions { quiescence };
    SearchRequest::new(1, variant, fen, history(moves), limit, options).unwrap()
}

fn run(request: &SearchRequest) -> SearchResult {
    search_with_progress(request, &SearchControl::default(), |_| {}).unwrap()
}

/// Plays the principal variation and returns the position it ends in.
fn replay(request: &SearchRequest, result: &SearchResult) -> Position {
    let mut p = request.position().clone();
    for m in &result.pv {
        p.apply(m.as_str()).unwrap();
    }
    p
}

fn after(p: &Position, m: &CoordinateMove) -> Position {
    let mut next = p.clone();
    next.apply(m.as_str()).unwrap();
    next
}

/// Plies until the side to move wins by force within `plies`, found by trying every line.
fn plies_to_win(p: &Position, plies: usize) -> Option<usize> {
    // A drawn position still has legal moves.
    if !matches!(p.game_state(), GameState::Play | GameState::Check) {
        return None;
    }
    (1..=plies).step_by(2).find(|&n| {
        p.legal_moves()
            .iter()
            .any(|m| loses_within(&after(p, m), n - 1))
    })
}

fn loses_within(p: &Position, plies: usize) -> bool {
    match p.game_state() {
        GameState::Mate | GameState::HillWin => true,
        GameState::Play | GameState::Check if plies > 0 => p
            .legal_moves()
            .iter()
            .all(|m| plies_to_win(&after(p, m), plies - 1).is_some()),
        _ => false,
    }
}

/// Plies until the side to move is mated when it resists as long as possible.
fn plies_to_loss(p: &Position, plies: usize) -> Option<usize> {
    (0..=plies).step_by(2).find(|&n| loses_within(p, n))
}

#[test]
fn mate_in_one_is_preferred_to_a_longer_mate_at_every_limit() {
    for quiescence in [false, true] {
        for limit in [
            SearchLimit::Depth(1),
            SearchLimit::Depth(2),
            SearchLimit::Depth(3),
            SearchLimit::Depth(5),
            SearchLimit::TimeMillis(2000),
        ] {
            let request = request(Variant::Standard, MATE_IN_ONE, &[], limit, quiescence);
            let result = run(&request);
            assert_eq!(result.score, WIN, "{limit:?}");
            assert_eq!(result.best_move.as_ref().unwrap().as_str(), "a6a8");
            assert_eq!(result.pv.len(), 1, "{limit:?}: {:?}", result.pv);
        }
    }
}

#[test]
fn a_won_game_ends_in_mate_against_a_shuffling_king() {
    // The first position is mate in one; the others need the engine to make progress each turn.
    for fen in [
        MATE_IN_ONE,
        MATE_IN_TWO,
        "8/8/8/4k3/8/8/1R6/R5K1 w - - 0 40",
    ] {
        let start = Position::from_fen(Variant::Standard, fen).unwrap();
        let mut p = start.clone();
        let mut played: Vec<String> = Vec::new();
        let mut session = SearchSession::default();
        while matches!(p.game_state(), GameState::Play | GameState::Check) {
            assert!(played.len() < 40, "{fen}: no mate after {played:?}");
            let m = if p.white_to_move() {
                let moves: Vec<_> = played.iter().map(String::as_str).collect();
                let limit = SearchLimit::TimeMillis(300);
                let request = request(Variant::Standard, fen, &moves, limit, true);
                let result = session
                    .search_with_progress(&request, &SearchControl::default(), |_| {})
                    .unwrap();
                result.best_move.unwrap()
            } else {
                // Return to the square just left whenever that is legal.
                let legal = p.legal_moves();
                let back = played.len().checked_sub(2).map(|i| {
                    let last = &played[i];
                    format!("{}{}", &last[2..4], &last[..2])
                });
                let shuffle = back.and_then(|b| legal.iter().find(|m| m.as_str() == b));
                shuffle.unwrap_or(&legal[0]).clone()
            };
            p.apply(m.as_str()).unwrap();
            played.push(m.as_str().to_string());
        }
        assert_eq!(p.game_state(), GameState::Mate, "{fen}: {played:?}");
        assert!(!p.white_to_move());
    }
}

#[test]
fn mate_in_two_returns_the_line_up_to_the_mating_move() {
    for limit in [
        SearchLimit::Depth(1),
        SearchLimit::Depth(2),
        SearchLimit::Depth(3),
        SearchLimit::Depth(4),
        SearchLimit::TimeMillis(2000),
    ] {
        let request = request(Variant::Standard, MATE_IN_TWO, &[], limit, true);
        let result = run(&request);
        assert_eq!(result.score, WIN, "{limit:?}");
        assert_eq!(result.pv.len(), 3, "{limit:?}: {:?}", result.pv);
        assert_eq!(result.pv.first(), result.best_move.as_ref());
        assert_eq!(replay(&request, &result).game_state(), GameState::Mate);
    }
}

#[test]
fn every_reported_iteration_has_a_line_ending_in_the_mate_it_claims() {
    // In the first two positions, checks beyond the depth limit show a slower mate first.
    let limit = SearchLimit::TimeMillis(2000);
    for fen in [
        "8/4R3/8/7R/p7/K7/8/2k5 w - - 0 40",
        "7k/8/K1R5/8/3R4/8/7p/8 w - - 0 40",
        MATE_IN_TWO,
    ] {
        let request = request(Variant::Standard, fen, &[], limit, true);
        let mut shortest = usize::MAX;
        let result = search_with_progress(&request, &SearchControl::default(), |event| {
            let (SearchEvent::Progress(result) | SearchEvent::Finished(result)) = event;
            if result.score == WIN {
                assert_eq!(result.pv.len() % 2, 1, "{:?}", result.pv);
                assert_eq!(replay(&request, &result).game_state(), GameState::Mate);
                assert!(result.pv.len() <= shortest, "a later iteration was slower");
                shortest = result.pv.len();
            }
        })
        .unwrap();
        assert_eq!(result.score, WIN, "{fen}");
        assert_eq!(
            Some(result.pv.len()),
            plies_to_win(request.position(), 5),
            "{fen}: {:?}",
            result.pv
        );
    }
}

#[test]
fn both_sides_play_the_exact_mate_distance() {
    for (variant, fen) in [
        (Variant::Standard, MATE_IN_ONE),
        (Variant::Standard, MATE_IN_TWO),
        (Variant::Chess960, MATE_IN_TWO),
        (Variant::Standard, "8/7B/5Q2/6p1/6k1/8/5K2/8 w - - 0 1"),
        (Variant::KingOfTheHill, "7k/8/8/8/8/3K4/R7/8 w - - 0 1"),
        (Variant::KingOfTheHill, "7k/8/8/8/8/8/2K5/1Q6 w - - 0 1"),
    ] {
        let start = Position::from_fen(variant, fen).unwrap();
        let distance = plies_to_win(&start, 3).unwrap();
        for depth in distance as u8..=4 {
            for quiescence in [false, true] {
                let limit = SearchLimit::Depth(depth);
                let winning = request(variant, fen, &[], limit, quiescence);
                let result = run(&winning);
                assert_eq!(result.score, WIN, "{variant:?} {fen} {depth}");
                assert_eq!(result.pv.len(), distance, "{variant:?} {fen} {depth}");

                // Every position in which the other side is lost, whichever move led there.
                for m in start.legal_moves() {
                    let lost = after(&start, &m);
                    let Some(plies @ 1..) = plies_to_loss(&lost, 2.min(depth.into())) else {
                        continue;
                    };
                    let losing = request(variant, &lost.fen(), &[], limit, quiescence);
                    let result = run(&losing);
                    assert_eq!(result.score, -WIN, "{variant:?} {fen} {m} {depth}");
                    assert_eq!(result.pv.len(), plies, "{variant:?} {fen} {m} {depth}");
                }
            }
        }
    }
}

#[test]
fn the_losing_side_chooses_the_longest_defense() {
    for fen in LOSING {
        for limit in [
            SearchLimit::Depth(4),
            SearchLimit::Depth(5),
            SearchLimit::TimeMillis(1000),
        ] {
            let request = request(Variant::Standard, fen, &[], limit, true);
            let p = request.position();
            let quickest = p
                .legal_moves()
                .iter()
                .filter_map(|m| plies_to_win(&after(p, m), 3))
                .min()
                .unwrap();
            assert_eq!(quickest, 1, "{fen}: no move loses at once");
            let result = run(&request);
            assert_eq!(result.score, -WIN, "{fen} {limit:?}");
            assert_eq!(result.pv.len(), 4, "{fen} {limit:?}: {:?}", result.pv);
            assert_eq!(replay(&request, &result).game_state(), GameState::Mate);
        }
    }
}

/// Black is mated in two at the latest, but some moves allow mate in one.
const LOSING: [&str; 3] = [
    "4k3/R7/8/8/3Q4/2K5/3p4/8 b - - 0 40",
    "2K5/k7/8/4R3/5p2/8/3Q4/8 b - - 0 40",
    "8/2p4K/k7/8/6R1/8/1Q6/8 b - - 0 40",
];

#[test]
fn a_winning_side_avoids_the_move_that_completes_a_repetition() {
    // Rb7+ would be mate in two, but it is the third occurrence of that position.
    let fen = "8/1R2k3/R7/8/8/8/8/6K1 b - - 0 40";
    let moves = ["e7d8", "b7b5", "d8e7", "b5b7", "e7d8", "b7b5", "d8e7"];
    for quiescence in [false, true] {
        for limit in [
            SearchLimit::Depth(1),
            SearchLimit::Depth(3),
            SearchLimit::TimeMillis(500),
        ] {
            let request = request(Variant::Standard, fen, &moves, limit, quiescence);
            let mut repeated = request.position().clone();
            repeated.apply("b5b7").unwrap();
            assert_eq!(repeated.game_state(), GameState::DrawRepetition);

            let result = run(&request);
            let best = result.best_move.as_ref().unwrap();
            assert_ne!(best.as_str(), "b5b7", "{limit:?}");
            assert!(result.score > 0, "{limit:?}: {}", result.score);
            if result.score == WIN {
                assert_eq!(replay(&request, &result).game_state(), GameState::Mate);
            }
        }
    }
}

#[test]
fn a_mate_beyond_the_fifty_move_limit_is_a_draw_but_one_on_it_wins() {
    for limit in [SearchLimit::Depth(1), SearchLimit::Depth(3)] {
        for halfmove in [98, 99] {
            let fen = format!("8/4k3/R7/1R6/8/8/8/6K1 w - - {halfmove} 90");
            let result = run(&request(Variant::Standard, &fen, &[], limit, true));
            if halfmove == 99 || matches!(limit, SearchLimit::Depth(3)) {
                assert_eq!(result.score, 0, "{halfmove} {limit:?}");
            }
            assert_ne!(result.score, WIN, "{halfmove} {limit:?}");
        }
        for (fen, plies) in [
            ("5k2/1R6/R7/8/8/8/8/6K1 w - - 99 90", 1),
            ("8/4k3/R7/1R6/8/8/8/6K1 w - - 97 90", 3),
        ] {
            let request = request(Variant::Standard, fen, &[], limit, true);
            let result = run(&request);
            assert_eq!(result.score, WIN, "{fen} {limit:?}");
            assert_eq!(result.pv.len(), plies, "{fen} {limit:?}");
            assert_eq!(replay(&request, &result).game_state(), GameState::Mate);
        }
    }
}

#[test]
fn one_session_keeps_mate_distances_while_the_game_advances() {
    let fen = "8/7B/5Q2/6p1/6k1/8/5K2/8 w - - 0 1";
    let mut session = SearchSession::default();
    let mut moves: Vec<String> = Vec::new();
    for expected in [3, 2, 1] {
        for depth in [expected as u8, 4, 5] {
            let moves: Vec<_> = moves.iter().map(String::as_str).collect();
            let limit = SearchLimit::Depth(depth);
            let request = request(Variant::Standard, fen, &moves, limit, true);
            let result = session
                .search_with_progress(&request, &SearchControl::default(), |_| {})
                .unwrap();
            let score = if expected % 2 == 1 { WIN } else { -WIN };
            assert_eq!(result.score, score, "{moves:?} at depth {depth}");
            assert_eq!(result.pv.len(), expected, "{moves:?} at depth {depth}");
        }
        let played: Vec<_> = moves.iter().map(String::as_str).collect();
        let limit = SearchLimit::Depth(3);
        let best = run(&request(Variant::Standard, fen, &played, limit, true))
            .best_move
            .unwrap();
        moves.push(best.as_str().to_string());
    }
}

#[test]
fn duck_prefers_the_shorter_win_and_the_longer_defense() {
    for (fen, depth, score, plies) in [
        ("8/8/3Q4/1R6/k7/3K3p/$7/8 w - - 0 40", 4, WIN, 3),
        ("8/2Q5/6$1/8/4R3/8/3K2p1/5k2 w - - 0 40", 4, WIN, 3),
        ("k3Q3/3$4/Q4p2/8/4K2p/3R1R2/8/8 b - - 0 40", 3, -WIN, 4),
        ("4Q1R1/5R2/5k2/7Q/1p3K2/2p5/7$/8 b - - 0 40", 3, -WIN, 4),
    ] {
        let request = request(Variant::Duck, fen, &[], SearchLimit::Depth(depth), true);
        let result = run(&request);
        assert_eq!(result.score, score, "{fen}");
        assert_eq!(result.pv.len(), plies, "{fen}: {:?}", result.pv);
        assert_eq!(replay(&request, &result).game_state(), GameState::Mate);
    }
}
