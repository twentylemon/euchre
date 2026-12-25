package org.lemon.euchre.strategies

import org.lemon.euchre.*

/** Bids the option with the most expected points, from `SimulatedCalls.evaluate` over `samples` deals of the unseen
  * cards. The other seats, and this seat's own later bids, are modelled as bidding like `others`, and every seat plays
  * tricks like `player`. If `scoreAware`, bids the option with the best chance of winning the game instead. Discards like `others`. Slow: it plays every option out on every sampled deal.
  */
final case class OracleBidder(
    samples: Int = 100,
    others: Bidder = RuleBidder.tuned,
    player: Player = PartnerHighLow,
    scoreAware: Boolean = false,
) extends Bidder:
  private def best(view: BidView, round: Int): Option[Call] =
    val decision = Decision.of(view, round)
    val values = SimulatedCalls.evaluate(decision, samples, others, player, view.rng)
    if scoreAware then SimulatedCalls.best(values, view.score, decision.weDeal) else SimulatedCalls.best(values)

  def orderUp(view: BidView): Option[Call] = best(view, 1)
  def callTrump(view: BidView): Option[Call] = best(view, 2)
  def stickTrump(view: BidView): Call = best(view, 2).get
  def discard(view: BidView, trump: Suit): Card = others.discard(view, trump)
