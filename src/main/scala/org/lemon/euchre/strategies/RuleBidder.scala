package org.lemon.euchre.strategies

import org.lemon.euchre.*

/** A count of a hand's tricks for a trump suit. Each trump counts its chance of winning a random trick it's in (1 for
  * the right bower, down to 0.38 for the nine). Each off-suit ace counts `offAce`, and each void counts `void` if the
  * hand holds a trump to ruff with.
  */
final case class HandStrength(offAce: Double, void: Double):
  def apply(hand: Cards, trump: Suit): Double =
    val trumps = hand.filter(_.isTrump(trump))
    val offAces = hand.filter(card => card.rank == Rank.Ace && !card.isTrump(trump)).size
    val voids = Suit.values.count(suit => hand.filter(_.effectiveSuit(trump) == suit).isEmpty)
    trumps.iterator.map(HandStrength.winChance(trump, _)).sum + offAce * offAces +
      (if trumps.nonEmpty then void * voids else 0)

object HandStrength:
  private val tricksPerCard = Seat.values.size * (1 until Seat.values.size).map(Card.all.size - _).product

  /** @return the chance `card` wins a random trick it's in */
  def winChance(trump: Suit, card: Card): Double = Ranking.trickWins(trump, card).toDouble / tricksPerCard

/** Bids when `strength` reaches the threshold for the bidder's seat.
  *
  * In round one the dealer counts the hand they'd keep after picking up. The dealer's partner counts only their hand,
  * since ordering up makes them go alone and the up card sits out with the dealer. The opponents count the up card
  * against them. In round two the bidder considers their strongest legal suit, with `next` added to the
  * strength of the turned down suit's colour. A stuck dealer names their strongest legal suit. Any call goes alone at
  * `alone` strength. The dealer discards to make a void if they can, keeping off-suit aces.
  *
  * @param orderUp the strength to order up from positions 1 to 3, then for the dealer to pick up. Position 2, the
  *   dealer's partner, always orders up alone.
  * @param call the strength to call in round two from positions 1 to 3
  * @param opponentsAlone whether the dealer's opponents only order up to go alone
  * @param shareFromEight whether to stop going alone from 8 points, where a march with a partner already wins the game.
  *   The dealer's partner still orders up alone.
  * @param lighterAtNine how much less strength a bid needs at 9 points, unless the other team is at 8, where a euchre
  *   would win them the game. At 9 to 9 passing is no safer, since any lost hand loses. The dealer's partner still
  *   orders up at their usual strength.
  */
final case class RuleBidder(
    strength: HandStrength,
    orderUp: Seq[Double],
    call: Seq[Double],
    next: Double,
    alone: Double,
    opponentsAlone: Boolean = false,
    shareFromEight: Boolean = false,
    lighterAtNine: Double = 0,
) extends Bidder:
  private def goesAlone(view: BidView, wanted: Boolean): Boolean =
    wanted && !(shareFromEight && view.score.us >= Game.winningScore - 2)

  private def bid(view: BidView, trump: Suit, value: Double, threshold: Double, alone: Boolean = false): Option[Call] =
    val oneToGo = view.score.us == Game.winningScore - 1 && view.score.them != Game.winningScore - 2
    val needed = if oneToGo then threshold - lighterAtNine else threshold
    Option.when(value >= needed)(Call(trump, alone = goesAlone(view, alone || value >= this.alone)))

  def orderUp(view: BidView): Option[Call] =
    val trump = view.upCard.suit
    val threshold = orderUp(view.position - 1)
    if view.isDealer then bid(view, trump, strength(RuleBidder.pickUp(view.hand, view.upCard), trump), threshold)
    else if view.seat == view.dealer.partner then
      Option.when(strength(view.hand, trump) >= threshold)(Call(trump, alone = true))
    else
      val value = strength(view.hand, trump) - HandStrength.winChance(trump, view.upCard)
      bid(view, trump, value, threshold, alone = opponentsAlone)

  private def strongest(view: BidView): (Suit, Double) =
    val turnedDown = view.upCard.suit
    Suit.values
      .filter(_ != turnedDown)
      .map(suit => suit -> (strength(view.hand, suit) + (if suit == turnedDown.sameColour then next else 0)))
      .maxBy(_._2)

  def callTrump(view: BidView): Option[Call] =
    val (trump, value) = strongest(view)
    bid(view, trump, value, call(view.position - 1))

  def stickTrump(view: BidView): Call =
    val (trump, value) = strongest(view)
    Call(trump, alone = goesAlone(view, value >= alone))

  def discard(view: BidView, trump: Suit): Card = RuleBidder.discard(view.hand, trump)

object RuleBidder:
  /** From `runRuleSweep 4000 2 1 0.01`. */
  val tuned: RuleBidder = RuleBidder(
    HandStrength(offAce = 0.6, void = 0.2),
    orderUp = Seq(2.25, 2.5, 2.25, 2.0),
    call = Seq(2.0, 2.0, 2.0),
    next = 0.25,
    alone = 2.75,
  )

  /** `tuned` with the changes that the simulated value of each bid suggested and that won in self-play. */
  val improved: RuleBidder = tuned.copy(
    strength = tuned.strength.copy(offAce = 0.5),
    orderUp = Seq(2.5, 2.5, 2.5, 1.75),
    opponentsAlone = true,
    shareFromEight = true,
    lighterAtNine = 0.5,
  )

  /** @return the card to discard: the lowest off-suit singleton that isn't an ace, which makes a void, else the
    *   lowest off-suit card that isn't an ace, else the lowest card
    */
  def discard(hand: Cards, trump: Suit): Card =
    val spare = hand.filter(card => !card.isTrump(trump) && card.rank != Rank.Ace)
    val singletons = spare.filter(card => hand.filter(_.effectiveSuit(trump) == card.effectiveSuit(trump)).size == 1)
    Ranking.worst(Seq(singletons, spare, hand).find(_.nonEmpty).get, trump)

  /** @return the dealer's hand after picking up `upCard` and discarding */
  def pickUp(hand: Cards, upCard: Card): Cards =
    val withUpCard = hand + upCard
    withUpCard - discard(withUpCard, upCard.suit)
