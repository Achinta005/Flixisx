//! Occurrence-based music queue adapter inspired by SimpMusic's MpvPlayerAdapter.
//! Keeps the original catalog/library items and intentional repeats intact while
//! separating display rows from resolved playback sources and pending choices.
use super::Item;

#[derive(Clone)]
pub(super) struct QueueEntry {
    pub occurrence_id: u64,
    pub item: Item,
}

#[derive(Clone)]
pub(super) struct PendingChoice {
    pub epoch: u64,
    pub index: usize,
    pub occurrence_id: u64,
}

/// Tracks how many upcoming tracks trigger a smart sliding-window refill.
pub(super) const SMART_REFILL_THRESHOLD: usize = 4;
/// Maximum number of recommendations appended in a single refill.
pub(super) const SMART_REFILL_BATCH: usize = 8;

/// Context for smart sliding-window radio/recommendations.
#[derive(Clone, Debug, Default, PartialEq, Eq)]
pub(super) struct QueueContext {
    pub label: String,
    pub seed_query: String,
    pub source_label: String,
}

#[derive(Default)]
pub(super) struct MusicQueue {
    next_id: u64,
    epoch: u64,
    entries: Vec<QueueEntry>,
    active_index: Option<usize>,
    pending: Option<PendingChoice>,
    context: Option<QueueContext>,
    refilling_epoch: Option<u64>,
}

impl MusicQueue {
    pub fn clear(&mut self) {
        self.epoch = self.epoch.wrapping_add(1);
        self.entries.clear();
        self.active_index = None;
        self.pending = None;
        self.context = None;
        self.refilling_epoch = None;
    }

    pub fn retain_access(&mut self, allowed: impl Fn(&Item) -> bool) {
        let active = self.active_occurrence_id();
        let count = self.entries.len();
        self.entries.retain(|entry| allowed(&entry.item));
        if count != self.entries.len() {
            self.active_index = self
                .entries
                .iter()
                .position(|e| Some(e.occurrence_id) == active);
            self.pending = None;
            self.epoch = self.epoch.wrapping_add(1);
            self.refilling_epoch = None;
        }
    }

    pub fn is_empty(&self) -> bool {
        self.entries.is_empty()
    }

    #[cfg(test)]
    pub fn len(&self) -> usize {
        self.entries.len()
    }

    pub fn entries(&self) -> &[QueueEntry] {
        &self.entries
    }

    pub fn context(&self) -> Option<&QueueContext> {
        self.context.as_ref()
    }

    pub fn set_context(&mut self, ctx: QueueContext) {
        self.context = Some(ctx);
    }

    pub fn is_refilling(&self) -> bool {
        self.refilling_epoch == Some(self.epoch)
    }

    pub fn mark_refilling(&mut self) {
        self.refilling_epoch = Some(self.epoch);
    }

    pub fn finish_refill(&mut self, epoch: u64) {
        if self.refilling_epoch == Some(epoch) {
            self.refilling_epoch = None;
        }
    }

    /// Number of entries strictly after the active occurrence (0 if nothing is active).
    pub fn upcoming_count(&self) -> usize {
        match self.active_index() {
            Some(idx) => self.entries.len().saturating_sub(idx + 1),
            None => self.entries.len(),
        }
    }

    pub fn needs_refill(&self) -> bool {
        self.context.is_some()
            && !self.is_refilling()
            && self.active_index().is_some()
            && self.upcoming_count() <= SMART_REFILL_THRESHOLD
    }

    /// Append deduplicated smart-queue recommendations if `epoch` still matches.
    pub fn append_smart(&mut self, epoch: u64, candidates: Vec<Item>, limit: usize) -> usize {
        if epoch != self.epoch {
            return 0;
        }
        self.finish_refill(epoch);
        let mut seen: std::collections::HashSet<String> = self
            .entries
            .iter()
            .map(|e| e.item.youtube_id().unwrap_or(&e.item.id).to_lowercase())
            .collect();
        let mut added = 0;
        for item in candidates {
            if added >= limit {
                break;
            }
            let key = item.youtube_id().unwrap_or(&item.id).to_lowercase();
            if seen.insert(key) {
                self.push(item);
                added += 1;
            }
        }
        added
    }

    pub fn active_index(&self) -> Option<usize> {
        self.active_index.filter(|&i| i < self.entries.len())
    }

    pub fn active_entry(&self) -> Option<&QueueEntry> {
        self.active_index().and_then(|i| self.entries.get(i))
    }

    pub fn active_occurrence_id(&self) -> Option<u64> {
        self.active_entry().map(|e| e.occurrence_id)
    }

    /// Append an item to the end of the queue without disturbing active playback.
    pub fn push(&mut self, item: Item) {
        self.next_id = self.next_id.wrapping_add(1);
        self.entries.push(QueueEntry {
            occurrence_id: self.next_id,
            item,
        });
    }

    /// Replace the queue with the displayed list, preserving order and intentional repeats.
    pub fn replace(&mut self, items: Vec<Item>) {
        self.epoch = self.epoch.wrapping_add(1);
        self.entries = items
            .into_iter()
            .map(|item| {
                self.next_id = self.next_id.wrapping_add(1);
                QueueEntry {
                    occurrence_id: self.next_id,
                    item,
                }
            })
            .collect();
        self.active_index = None;
        self.pending = None;
        self.refilling_epoch = None;
    }

    /// Commit an active occurrence index if it is in bounds.
    pub fn set_active(&mut self, index: usize) -> Option<QueueEntry> {
        if index < self.entries.len() {
            self.active_index = Some(index);
            self.pending = None;
            Some(self.entries[index].clone())
        } else {
            None
        }
    }

    /// Store a pending choice (e.g. Choose recording dialog) without touching active playback.
    pub fn set_pending(&mut self, index: usize) -> Option<PendingChoice> {
        let entry = self.entries.get(index)?;
        let choice = PendingChoice {
            epoch: self.epoch,
            index,
            occurrence_id: entry.occurrence_id,
        };
        self.pending = Some(choice.clone());
        Some(choice)
    }

    pub fn clear_pending(&mut self) {
        self.pending = None;
    }

    /// Consume a pending choice only if it still matches the current queue epoch and occurrence.
    pub fn take_matching_pending(
        &mut self,
        epoch: u64,
        occurrence_id: u64,
    ) -> Option<PendingChoice> {
        let matches = self
            .pending
            .as_ref()
            .is_some_and(|p| p.epoch == epoch && p.occurrence_id == occurrence_id);
        if matches {
            self.pending.take()
        } else {
            None
        }
    }

    pub fn current_epoch(&self) -> u64 {
        self.epoch
    }

    /// Find the next playable occurrence strictly after `from`, skipping unavailable items.
    pub fn next_playable<F>(&self, from: usize, is_playable: F) -> Option<usize>
    where
        F: Fn(&Item) -> bool,
    {
        ((from + 1)..self.entries.len()).find(|&i| is_playable(&self.entries[i].item))
    }

    /// Find the previous playable occurrence strictly before `from`, skipping unavailable items.
    pub fn prev_playable<F>(&self, from: usize, is_playable: F) -> Option<usize>
    where
        F: Fn(&Item) -> bool,
    {
        (0..from)
            .rev()
            .find(|&i| is_playable(&self.entries[i].item))
    }

    /// Find the first playable occurrence starting at or after `start`.
    pub fn first_playable_from<F>(&self, start: usize, is_playable: F) -> Option<usize>
    where
        F: Fn(&Item) -> bool,
    {
        (start..self.entries.len()).find(|&i| is_playable(&self.entries[i].item))
    }

    pub fn has_next_playable<F>(&self, is_playable: F) -> bool
    where
        F: Fn(&Item) -> bool,
    {
        self.active_index()
            .and_then(|i| self.next_playable(i, is_playable))
            .is_some()
    }

    pub fn has_prev_playable<F>(&self, is_playable: F) -> bool
    where
        F: Fn(&Item) -> bool,
    {
        self.active_index()
            .and_then(|i| self.prev_playable(i, is_playable))
            .is_some()
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::models::Track;
    use std::sync::Arc;

    fn item(id: &str) -> Item {
        Arc::new(Track {
            id: id.into(),
            title: id.into(),
            ..Default::default()
        })
    }

    #[test]
    fn revocation_preserves_other_queue_entries_and_the_active_occurrence() {
        let mut queue = MusicQueue::default();
        queue.replace(vec![item("removed"), item("playing"), item("next")]);
        queue.set_active(1);
        let playing = queue.active_occurrence_id();
        queue.retain_access(|track| track.id != "removed");
        assert_eq!(queue.active_index(), Some(0));
        assert_eq!(queue.active_occurrence_id(), playing);
        queue.retain_access(|track| track.id != "playing");
        assert_eq!(queue.active_index(), None);
        assert_eq!(queue.entries()[0].item.id, "next");
    }

    #[test]
    fn mixed_album_with_repeats_preserves_order_and_skips_missing() {
        let mut q = MusicQueue::default();
        // 8-song album where 1, 3, 3 (repeat), 7 are available (0-indexed: 0, 2, 5, 6)
        q.replace(vec![
            item("t1"),
            item("t2_missing"),
            item("t3"),
            item("t4_missing"),
            item("t5_missing"),
            item("t3"),
            item("t7"),
            item("t8_missing"),
        ]);
        let playable = |it: &Item| !it.id.contains("missing");

        assert_eq!(q.len(), 8);
        let occ_first_t3 = q.entries()[2].occurrence_id;
        let occ_second_t3 = q.entries()[5].occurrence_id;
        assert_ne!(occ_first_t3, occ_second_t3);

        q.set_active(2);
        assert_eq!(q.prev_playable(2, playable), Some(0));
        assert_eq!(q.next_playable(2, playable), Some(5));
        assert_eq!(q.next_playable(5, playable), Some(6));
        assert_eq!(q.next_playable(6, playable), None);
    }

    #[test]
    fn stale_pending_choice_is_ignored_after_new_queue() {
        let mut q = MusicQueue::default();
        q.replace(vec![item("a"), item("b")]);
        let pending = q.set_pending(1).unwrap();
        assert!(q.active_entry().is_none());

        // User starts a new queue before confirming the old dialog.
        q.replace(vec![item("c"), item("d")]);
        assert!(q
            .take_matching_pending(pending.epoch, pending.occurrence_id)
            .is_none());
    }

    #[test]
    fn smart_refill_deduplicates_and_ignores_stale_epoch() {
        let mut q = MusicQueue::default();
        q.replace(vec![item("a"), item("b")]);
        q.set_context(QueueContext {
            label: "Similar to b".into(),
            seed_query: "Artist songs".into(),
            source_label: "Home".into(),
        });
        q.set_active(1);
        assert!(q.needs_refill());
        let epoch = q.current_epoch();
        q.mark_refilling();
        assert!(!q.needs_refill());

        let added = q.append_smart(epoch, vec![item("b"), item("c"), item("d"), item("c")], 8);
        assert_eq!(added, 2);
        assert_eq!(q.len(), 4);
        assert!(!q.is_refilling());

        // Stale refill from an old epoch must be ignored.
        q.replace(vec![item("x")]);
        assert_eq!(q.append_smart(epoch, vec![item("y")], 8), 0);
        assert_eq!(q.len(), 1);
    }
}
