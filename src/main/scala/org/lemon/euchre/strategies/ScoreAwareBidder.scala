package org.lemon.euchre.strategies

import org.lemon.euchre.*
import org.lemon.euchre.strategies.LearnedBidder.Key
import org.lemon.euchre.SimulatedCalls.Kind

import scala.io.{Codec, Source}
import scala.util.Using

/** Bids the option that gives the bidder's team the best chance of winning the game from the current score. Like
  * `LearnedBidder`, but predicts the chance of each of `WinChance.outcomes` instead of the mean points, and weighs them
  * with `winChance`. Never goes alone without a trump. Discards like `RuleBidder`.
  *
  * @param models a linear model on `BidFeatures` for each of `WinChance.outcomes`. The predicted chances always sum to 1,
  *   but one on its own can be a little below 0 or above 1.
  */
final case class ScoreAwareBidder(models: Map[Key, Map[Int, Vector[Double]]], winChance: WinChance = WinChance.selfPlay)
    extends Bidder:
  def predict(decision: Decision, bid: Option[Call]): Map[Int, Double] =
    val features = BidFeatures(decision, bid)
    models(Key.of(decision, bid)).view.mapValues(_.iterator.zip(features).map(_ * _).sum).toMap

  def best(decision: Decision, score: Score): Option[Call] =
    BidFeatures.sensibleOptions(decision).maxBy(bid =>
      winChance.expected(predict(decision, bid), score, decision.weDeal)
    )

  def orderUp(view: BidView): Option[Call] = best(Decision.of(view, 1), view.score)
  def callTrump(view: BidView): Option[Call] = best(Decision.of(view, 2), view.score)
  def stickTrump(view: BidView): Call = best(Decision.of(view, 2), view.score).get
  def discard(view: BidView, trump: Suit): Card = RuleBidder.discard(view.hand, trump)

  /** @return a `round,position,kind,feature` line for each feature, with its weight for each of `WinChance.outcomes` */
  def toCsv: Seq[String] =
    for
      (key, weights) <- models.toSeq.sortBy((key, _) => (key.round, key.position, key.kind.ordinal))
      (name, i) <- BidFeatures.names(key.round, key.kind).zipWithIndex
    yield (Seq(key.round, key.position, key.kind, name) ++ WinChance.outcomes.map(weights(_)(i))).mkString(",")

object ScoreAwareBidder:
  def fromCsv(lines: Seq[String]): ScoreAwareBidder =
    val rows = lines.map(_.split(",")).map(row =>
      (Key(row(0).toInt, row(1).toInt, Kind.valueOf(row(2))), row(3), row.drop(4).map(_.toDouble))
    )
    ScoreAwareBidder(rows.groupBy(_._1).map((key, rows) =>
      val byName = rows.map((_, name, weights) => name -> weights).toMap
      val ordered = BidFeatures.names(key.round, key.kind).map(byName)
      key -> WinChance.outcomes.zipWithIndex.map((points, i) => points -> ordered.map(_(i)).toVector).toMap
    ))

  /** The weights in `score-aware-bidder.csv`, written by `runScoreAwareFit`. */
  lazy val fitted: ScoreAwareBidder =
    fromCsv(Using.resource(Source.fromResource("score-aware-bidder.csv")(using Codec.UTF8))(_.getLines().toVector))
