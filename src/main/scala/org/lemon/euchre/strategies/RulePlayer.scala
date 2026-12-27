package org.lemon.euchre.strategies

import org.lemon.euchre.*

/** Plays tricks by rules a person can remember. Each can be turned off, which leaves that play to the other rules or to
  * `PartnerHighLow`. Only looks at its hand, the current trick and who called.
  *
  * Leading:
  *   - The calling team leads its highest trump if it has a bower or at least two trumps (`drawTrump`).
  *   - Otherwise lead an off-suit ace, from the shortest suit, or else the highest off-suit card. Only lead trump with
  *     nothing else left (`saveTrump`).
  *
  * Following:
  *   - If partner is winning, play low. If someone has yet to play, still win with an off-suit ace (`playAces`).
  *   - Otherwise win if possible. Ruff, and win from the last seat, with the lowest card that does it. In any other
  *     seat win with the highest card (`winCheaply`).
  *   - When not winning, throw off the lowest card but keep off-suit aces. With a trump to ruff with, make a void first
  *     if possible (`makeVoids`).
  */
final case class RulePlayer(
    drawTrump: Boolean = true,
    saveTrump: Boolean = true,
    playAces: Boolean = true,
    winCheaply: Boolean = true,
    makeVoids: Boolean = true,
) extends Player:
  def play(view: PlayView): Card = if view.trick.isEmpty then lead(view) else follow(view)

  private def lead(view: PlayView): Card =
    val trump = view.trump
    val (trumps, offSuit) = view.hand.toSeq.partition(_.isTrump(trump))
    val strongTrumps = trumps.size >= 2 || trumps.exists(card => card.isRightBower(trump) || card.isLeftBower(trump))
    if drawTrump && view.seat.team == view.caller.team && strongTrumps then trumps.maxBy(Ranking.score(trump, _))
    else if !saveTrump || offSuit.isEmpty then PartnerHighLow.play(view)
    else
      val aces = offSuit.filter(_.rank == Rank.Ace)
      if aces.isEmpty then offSuit.maxBy(Ranking.score(trump, _))
      else aces.minBy(ace => offSuit.count(_.suit == ace.suit))

  private def follow(view: PlayView): Card =
    val trump = view.trump
    val winners = view.playable.filter(card => (view.trick :+ (view.seat -> card)).winner == view.seat)
    val last = view.isComplete(view.trick :+ (view.seat -> view.playable.iterator.next()))
    val ace = winners.filter(card => card.rank == Rank.Ace && !card.isTrump(trump))
    if view.trick.winner == view.partner then
      if playAces && !last && ace.nonEmpty then ace.iterator.next() else low(view)
    else if winners.isEmpty then low(view)
    else
      val ruffing = view.trick.leadSuit != trump && winners.iterator.forall(_.isTrump(trump))
      if winCheaply && (last || ruffing) then Ranking.worst(winners, trump) else Ranking.best(winners, trump)

  private def low(view: PlayView): Card =
    val spare = view.playable.filter(card => !card.isTrump(view.trump) && card.rank != Rank.Ace)
    if !makeVoids then PartnerHighLow.play(view)
    else if spare.isEmpty || view.hand.iterator.exists(_.isTrump(view.trump)) then
      RuleBidder.discard(view.playable, view.trump)
    else Ranking.worst(spare, view.trump)
