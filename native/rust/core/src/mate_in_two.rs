use crate::{GameState, Position, Variant};

impl Position {
    /// Whether the side to move can force checkmate on its second move, but not its first.
    /// Every legal defense must allow mate; a stalemate or any other draw refutes the key.
    /// The PGN solution is deliberately irrelevant to this proof.
    pub fn is_mate_in_two(&self) -> bool {
        if !matches!(self.variant, Variant::Standard | Variant::Chess960) || !self.is_ongoing() {
            return false;
        }
        let first_moves: Vec<_> = self
            .legal_internal()
            .into_iter()
            .map(|m| self.make(m))
            .collect();
        if first_moves
            .iter()
            .any(|p| p.game_state() == GameState::Mate)
        {
            return false;
        }
        first_moves.iter().any(|after_key| {
            after_key.is_ongoing()
                && after_key.legal_internal().into_iter().all(|reply| {
                    let after_reply = after_key.make(reply);
                    after_reply.is_ongoing()
                        && after_reply
                            .legal_internal()
                            .into_iter()
                            .any(|m| after_reply.make(m).game_state() == GameState::Mate)
                })
        })
    }

    fn is_ongoing(&self) -> bool {
        matches!(self.game_state(), GameState::Play | GameState::Check)
    }
}
