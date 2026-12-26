package org.lemon.euchre

import org.lemon.euchre.SimulatedCalls.Kind
import org.lemon.euchre.strategies.*
import org.scalacheck.*
import org.scalacheck.Arbitrary.*

import scala.collection.mutable
import scala.util.Random

object Generators:
  given Arbitrary[Suit] = Arbitrary(Gen.oneOf(Suit.values.toSeq))
  given Arbitrary[Rank] = Arbitrary(Gen.oneOf(Rank.values.toSeq))
  given Arbitrary[Seat] = Arbitrary(Gen.oneOf(Seat.values.toSeq))
  given Arbitrary[Team] = Arbitrary(Gen.oneOf(Team.values.toSeq))
  given Arbitrary[Card] = Arbitrary(Gen.oneOf(Card.all))
  given Arbitrary[Cards] = Arbitrary(Gen.choose(0, Cards.all.bits).map(Cards.fromBits))

  val deck: Gen[Seq[Card]] = arbitrary[Long].map(seed => Random(seed).shuffle(Card.all))

  /** @return a trick with between `minSize` and `maxSize` cards, and the cards not in it */
  def trickAndRest(minSize: Int, maxSize: Int): Gen[(Trick, Seq[Card])] =
    for
      trump <- arbitrary[Suit]
      leader <- arbitrary[Seat]
      size <- Gen.choose(minSize, maxSize)
      cards <- deck
    yield
      val trick = cards.take(size).zipWithIndex.foldLeft(Trick(trump))((trick, play) =>
        trick :+ (leader.offset(play._2) -> play._1)
      )
      (trick, cards.drop(size))

  def trick(minSize: Int, maxSize: Int): Gen[Trick] = trickAndRest(minSize, maxSize).map(_._1)

  val nonEmptyCards: Gen[Cards] = Gen.choose(1, Cards.all.bits).map(Cards.fromBits)

  /** Any seat's bid in either round, whether or not real bidders would have passed before it. */
  val decisions: Gen[Decision] =
    for
      cards <- deck
      seat <- arbitrary[Seat]
      dealer <- arbitrary[Seat]
      round <- Gen.oneOf(1, 2)
    yield Decision(seat, dealer, Cards.from(cards.take(Game.handSize)), cards(Game.handSize), round)

  /** The key of every model a fitted bidder needs. */
  val modelKeys: Seq[LearnedBidder.Key] =
    for
      round <- Seq(1, 2)
      position <- 1 to 4
      kind <- Kind.values
      if !(round == 1 && position == 2 && kind == Kind.Partner) && !(round == 2 && position == 4 && kind == Kind.Pass)
    yield LearnedBidder.Key(round, position, kind)

  def parse(card: String): Card = Card.all.find(_.toString == card).get
  def cards(cards: String): Cards = Cards.from(cards.split(" ").map(parse))

  /** Orders up, calls and goes alone at random, so games reach every bidding branch. */
  trait RandomBidder extends Bidder:
    def orderUp(view: BidView): Option[Call] =
      Option.when(view.rng.nextInt(4) == 0)(Call(view.upCard.suit, alone = view.rng.nextBoolean()))
    def callTrump(view: BidView): Option[Call] =
      Option.when(view.rng.nextInt(3) == 0)(stickTrump(view))
    def stickTrump(view: BidView): Call =
      val suits = Suit.values.filter(_ != view.upCard.suit)
      Call(suits(view.rng.nextInt(suits.size)), alone = view.rng.nextInt(4) == 0)
    def discard(view: BidView, trump: Suit): Card =
      val cards = view.hand.toSeq
      cards(view.rng.nextInt(cards.size))

  /** Plays like `player`, bids at random and records every `PlayView` it sees. */
  final class Spy(player: Player, views: mutable.Buffer[PlayView]) extends Strategy, RandomBidder:
    val name = "Spy"
    def play(view: PlayView): Card =
      views += view
      player.play(view)

  /** Plays one hand with every seat spying on `player`.
    * @return the result and every `PlayView`, in play order
    */
  def spyHand(player: Player, seed: Long, dealer: Seat): (HandResult, Seq[PlayView]) =
    val views = mutable.Buffer.empty[PlayView]
    val spy = Spy(player, views)
    val result = Game(Seat.values.map(_ -> spy).toMap, Random(seed)).playHand(dealer, Random(~seed).shuffle(Card.all))
    (result, views.toSeq)

  val allPlayers: Seq[Player] = Strategies.all
