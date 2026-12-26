package org.lemon.euchre.strategies

import org.lemon.euchre.*

import scala.annotation.tailrec

/** Plays each playable card out to the end of the hand on `samples` deals of the unseen cards, with every seat playing
  * like `player` afterwards, and plays the card with the most expected points. Plays like `player` on a tie.
  *
  * @param player must only look at its hand and the current trick, since the playouts don't update what it knows
  * @param bidder if given, only uses deals where every other seat bidding like this would have bid as it did. If none
  *   turn up, it uses any deal.
  */
final case class SimulatedPlayer(
    samples: Int = 50,
    player: Player = PartnerHighLow,
    bidder: Option[Bidder] = None,
) extends Player:
  def play(view: PlayView): Card =
    val usual = player.play(view)
    val candidates = usual +: view.playable.toSeq.filter(_ != usual)
    if candidates.size == 1 then usual
    else
      val deals = sample(view)
      candidates.maxBy(card => deals.map(deal => deal.weight * points(view, deal.hands, card)).sum)

  /** @return up to `samples` deals, fewer only if deals that fit the bidding are rare */
  def sample(view: PlayView): Seq[SampledDeal] =
    def deals = Iterator.continually(SampledDeal(view)).take(SimulatedPlayer.maxAttempts).flatten
    val fitting = bidder.fold(deals)(bidder => deals.filter(_.fitsBidding(view, bidder))).take(samples).toVector
    if fitting.isEmpty then deals.take(samples).toVector else fitting

  /** @return the points this seat's team gets for the hand if it plays `card`, negative if the other team scores */
  def points(view: PlayView, hands: Vector[Cards], card: Card): Int =
    val active = Seat.values.size - view.sittingOut.size
    def after(seat: Seat) = if view.sittingOut.contains(seat.next) then seat.next.next else seat.next

    @tailrec
    def playOut(trick: Trick, seat: Seat, hands: Vector[Cards], callerTricks: Int): Int =
      if trick.size == active then
        val winner = trick.winner
        val won = callerTricks + (if winner.team == view.caller.team then 1 else 0)
        if hands(winner.ordinal).isEmpty then won else playOut(Trick(view.trump), winner, hands, won)
      else
        val hand = hands(seat.ordinal)
        val card = player.play(view.copy(seat = seat, hand = hand, trick = trick))
        playOut(trick :+ (seat -> card), after(seat), hands.updated(seat.ordinal, hand - card), callerTricks)

    val callerTricks = playOut(
      view.trick :+ (view.seat -> card),
      after(view.seat),
      hands.updated(view.seat.ordinal, view.hand - card),
      view.tricks.count(_.winner.team == view.caller.team)
    )
    val made = Game.points(callerTricks, view.alone)
    val callerPoints = if made > 0 then made else -Game.euchrePoints
    if view.seat.team == view.caller.team then callerPoints else -callerPoints

object SimulatedPlayer:
  /** @return a `SimulatedPlayer` with `samples` samples, or `PartnerHighLow` if there are none */
  def orPartnerHighLow(samples: Int): Player = if samples == 0 then PartnerHighLow else SimulatedPlayer(samples)

  private val maxAttempts = 2000
