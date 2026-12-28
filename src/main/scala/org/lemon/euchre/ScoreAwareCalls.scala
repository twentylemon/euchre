package org.lemon.euchre

import org.lemon.euchre.strategies.*

import java.nio.file.{Files, Path}
import scala.collection.parallel.CollectionConverters.*
import scala.jdk.CollectionConverters.*

object ScoreAwareCalls:
  def fit(examples: Seq[Example], ridge: Double): ScoreAwareBidder =
    val rows =
      for
        example <- examples
        value <- example.values
      yield LearnedBidder.Key.of(example.decision, value.bid) ->
        (BidFeatures(example.decision, value.bid), value.outcomes)
    ScoreAwareBidder(
      rows.groupMap(_._1)(_._2).par.mapValues(rows =>
        WinChance.outcomes.map(points =>
          points -> LearnedCalls.leastSquares(rows.map((features, outcomes) => features -> outcomes(points)), ridge)
        ).toMap
      ).seq.toMap
    )

  /** @return the chance of winning that `choose` gives up per decision, against the best simulated bid at `score` */
  def regret(examples: Seq[Example], score: Score)(choose: Example => Option[Call]): Double =
    examples.iterator.map { example =>
      def chance(value: BidValue) = WinChance.selfPlay.expected(value.outcomes, score, example.decision.weDeal)
      example.values.map(chance).max - chance(example.values.find(_.bid == choose(example)).get)
    }.sum / examples.size

  /** Plays `games` seeded games from each side, split into independent chunks that run in parallel. */
  def winRate(bidder: Bidder, other: Bidder, player: Player, games: Int, seed: Long): Double =
    val chunks = 50
    Tournament.chunks(games, chunks).zipWithIndex.par
      .map((size, chunk) => size * LearnedCalls.headToHead(bidder, other, player, size, seed * chunks + chunk)._2)
      .sum / games

  val reportScores: Seq[Score] =
    Seq(Score(0, 0), Score(5, 5), Score(9, 5), Score(5, 9), Score(8, 8), Score(9, 8), Score(8, 9), Score(9, 9))

/** Fits `ScoreAwareBidder` to `runOracleData`'s output and writes its weights, then compares its bids with
  * `LearnedBidder.fitted`'s on a held-out dataset: `runScoreAwareFit <train.csv> <test.csv> <weights.csv> [ridge=1]`.
  */
@main
def runScoreAwareFit(args: String*): Unit =
  import ScoreAwareCalls.*
  val (train, test) = (LearnedCalls.read(args(0)), LearnedCalls.read(args(1)))
  val bidder = fit(train, args.lift(3).fold(1.0)(_.toDouble))
  Files.write(Path.of(args(2)), bidder.toCsv.asJava)
  def share(bids: Seq[Option[Call]], kind: SimulatedCalls.Kind) =
    100.0 * bids.count(SimulatedCalls.kind(_) == kind) / bids.size
  println("| score, us–them | win chance given up, learned | score-aware | calls, learned | score-aware "
    + "| lone calls, learned | score-aware |")
  println("| --- | ---: | ---: | ---: | ---: | ---: | ---: |")
  val learned = test.map(example => example -> LearnedBidder.fitted.best(example.decision)).toMap
  reportScores.foreach { score =>
    val aware = test.map(example => example -> bidder.best(example.decision, score)).toMap
    val cells = Seq(learned, aware).map(bids =>
      val calls = bids.values.toSeq
      (
        100 * regret(test, score)(bids),
        100 - share(calls, SimulatedCalls.Kind.Pass),
        share(calls, SimulatedCalls.Kind.Alone)
      )
    )
    val Seq(l, a) = cells: @unchecked
    println(f"| ${score.us}–${score.them} | ${l._1}%.2f%% | ${a._1}%.2f%% | ${l._2}%.1f%% | ${a._2}%.1f%% "
      + f"| ${l._3}%.1f%% | ${a._3}%.1f%% |")
  }

/** Plays `ScoreAwareBidder.fitted` against the other bidders, and the score-aware oracle against the one that ignores
  * the score. Every seat plays tricks like `play`, as in `CardPlay.named`:
  * `runScoreAwareMatch [games=50000] [oracleGames=1000] [seed=1] [play=0]`.
  */
@main
def runScoreAwareMatch(args: String*): Unit =
  val games = args.lift(0).fold(50000)(_.toInt)
  val oracleGames = args.lift(1).fold(1000)(_.toInt)
  val seed = args.lift(2).fold(1L)(_.toLong)
  val play = CardPlay.named(args.lift(3).getOrElse("0"))
  def row(name: String, bidder: Bidder, other: Bidder, games: Int) =
    val rate = ScoreAwareCalls.winRate(bidder, other, play, games, seed)
    println(f"| $name | ${2 * games} | ${100 * rate}%.2f%% | ±${100 * math.sqrt(0.25 / (2 * games))}%.2f%% |")
  println("| match | games | game wins | standard error |")
  println("| --- | ---: | ---: | ---: |")
  row("ScoreAwareBidder vs LearnedBidder", ScoreAwareBidder.fitted, LearnedBidder.fitted, games)
  row("ScoreAwareBidder vs RuleBidder.tuned", ScoreAwareBidder.fitted, RuleBidder.tuned, games)
  row("LearnedBidder vs RuleBidder.tuned", LearnedBidder.fitted, RuleBidder.tuned, games)
  if oracleGames > 0 then
    val oracle = OracleBidder(100, player = play)
    row("score-aware oracle vs oracle", oracle.copy(scoreAware = true), oracle, oracleGames)
