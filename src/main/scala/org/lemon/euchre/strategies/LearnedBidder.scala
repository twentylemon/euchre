package org.lemon.euchre.strategies

import org.lemon.euchre.*
import org.lemon.euchre.SimulatedCalls.Kind

import scala.io.{Codec, Source}
import scala.util.Using

/** A hand and the up card as numbers, for predicting the points a bid is worth. */
object BidFeatures:
  private val strength = RuleBidder.tuned.strength
  private val trumpScores = Ranking.minTrumpScore to Ranking.rightBower

  private val suitNames =
    trumpScores.map(score => s"trump $score") ++ Seq(
      "trumps squared",
      "off aces",
      "off kings",
      "voids",
      "ruffs",
      "both bowers",
      "bowers and off aces",
      "strength squared",
      "strength cubed"
    )
  private val upCardNames = Seq("up card", "up jack")

  private val passNames: Map[Int, Seq[String]] = Map(
    1 -> (suitNames ++ upCardNames ++ Seq("next strength", "best other strength", "best other strength squared")),
    2 -> Seq("next strength", "best strength", "best strength squared", "trumps in turned down suit"),
  )
  private val callNames: Map[Int, Seq[String]] = Map(
    1 -> (suitNames ++ upCardNames),
    2 -> (suitNames ++ Seq("next", "next with the left bower turned down")),
  )

  def names(round: Int, kind: Kind): Seq[String] =
    "intercept" +: (if kind == Kind.Pass then passNames(round) else callNames(round))

  private def indicator(condition: Boolean): Double = if condition then 1 else 0

  private def suit(hand: Cards, trump: Suit): Seq[Double] =
    val trumps = hand.filter(_.isTrump(trump))
    val offSuit = hand -- trumps
    val voids = Suit.values.count(suit => suit != trump && offSuit.filter(_.suit == suit).isEmpty)
    val bowers = trumps.filter(_.rank == Rank.Jack).size
    val offAces = offSuit.filter(_.rank == Rank.Ace).size
    val total = strength(hand, trump)
    trumpScores.map(score => indicator(trumps.iterator.exists(Ranking.score(trump, _) == score))) ++ Seq(
      trumps.size * trumps.size,
      offAces,
      offSuit.filter(_.rank == Rank.King).size,
      voids,
      math.min(voids, trumps.size),
      indicator(bowers == 2),
      bowers * offAces,
      total * total,
      total * total * total,
    )

  private def upCard(card: Card): Seq[Double] =
    Seq(HandStrength.winChance(card.suit, card), indicator(card.rank == Rank.Jack))

  private def pass(decision: Decision): Seq[Double] =
    val turnedUp = decision.upCard.suit
    val strengths = Suit.values.filter(_ != turnedUp).map(suit => suit -> strength(decision.hand, suit)).toMap
    val (next, best) = (strengths(turnedUp.sameColour), strengths.values.max)
    if decision.round == 1 then
      suit(decision.hand, turnedUp) ++ upCard(decision.upCard) ++ Seq(next, best, best * best)
    else Seq(next, best, best * best, decision.hand.filter(_.isTrump(turnedUp)).size)

  /** @return the hand a caller would play: the one they'd keep after picking up for the dealer in round one */
  def callingHand(decision: Decision): Cards =
    if decision.round == 1 && decision.seat == decision.dealer then RuleBidder.pickUp(decision.hand, decision.upCard)
    else decision.hand

  /** @return the decision's options without lone calls that hold no trump, where a fitted model only extrapolates */
  def sensibleOptions(decision: Decision): Seq[Option[Call]] =
    decision.options.filter(_.forall(call =>
      !call.alone || callingHand(decision).filter(_.isTrump(call.trump)).nonEmpty
    ))

  private def call(decision: Decision, trump: Suit): Seq[Double] =
    val hand = suit(callingHand(decision), trump)
    if decision.round == 1 then hand ++ upCard(decision.upCard)
    else
      val next = trump == decision.upCard.suit.sameColour
      hand ++ Seq(indicator(next), indicator(next && decision.upCard.rank == Rank.Jack))

  /** @return a value for each of `names(decision.round, SimulatedCalls.kind(bid))` */
  def apply(decision: Decision, bid: Option[Call]): Vector[Double] =
    (1.0 +: bid.fold(pass(decision))(bid => call(decision, bid.trump))).toVector

/** Bids the option predicted to win the bidder's team the most points. Each round, seat and kind of bid has its own
  * linear model of the points on `BidFeatures`, fitted to `SimulatedCalls`. Never goes alone without a trump. Discards like `RuleBidder`.
  */
final case class LearnedBidder(models: Map[LearnedBidder.Key, Vector[Double]]) extends Bidder:
  def predict(decision: Decision, bid: Option[Call]): Double =
    val weights = models(LearnedBidder.Key.of(decision, bid))
    weights.iterator.zip(BidFeatures(decision, bid)).map(_ * _).sum

  def best(decision: Decision): Option[Call] =
    BidFeatures.sensibleOptions(decision).maxBy(predict(decision, _))

  def orderUp(view: BidView): Option[Call] = best(Decision.of(view, 1))
  def callTrump(view: BidView): Option[Call] = best(Decision.of(view, 2))
  def stickTrump(view: BidView): Call = best(Decision.of(view, 2)).get
  def discard(view: BidView, trump: Suit): Card = RuleBidder.discard(view.hand, trump)

  /** @return a `round,position,kind,feature,weight` line for each weight */
  def toCsv: Seq[String] =
    for
      (key, weights) <- models.toSeq.sortBy((key, _) => (key.round, key.position, key.kind.ordinal))
      (name, weight) <- BidFeatures.names(key.round, key.kind).zip(weights)
    yield s"${key.round},${key.position},${key.kind},$name,$weight"

object LearnedBidder:
  final case class Key(round: Int, position: Int, kind: Kind)

  object Key:
    def of(decision: Decision, bid: Option[Call]): Key =
      Key(decision.round, decision.position, SimulatedCalls.kind(bid))

  def fromCsv(lines: Seq[String]): LearnedBidder =
    val weights = lines.map(_.split(",")).map { case Array(round, position, kind, name, weight) =>
      (Key(round.toInt, position.toInt, Kind.valueOf(kind)), name, weight.toDouble)
    }
    LearnedBidder(weights.groupBy(_._1).map((key, rows) =>
      val byName = rows.map((_, name, weight) => name -> weight).toMap
      key -> BidFeatures.names(key.round, key.kind).map(byName).toVector
    ))

  /** The weights in `learned-bidder.csv`, written by `runLearnedFit`. */
  lazy val fitted: LearnedBidder =
    fromCsv(Using.resource(Source.fromResource("learned-bidder.csv")(using Codec.UTF8))(_.getLines().toVector))
