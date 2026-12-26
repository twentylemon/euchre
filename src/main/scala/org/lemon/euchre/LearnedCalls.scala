package org.lemon.euchre

import org.lemon.euchre.strategies.*

import java.nio.file.{Files, Path}
import scala.collection.parallel.CollectionConverters.*
import scala.jdk.CollectionConverters.*

/** A decision with the simulated points of each option, and the bid made by the bidder it was simulated with. */
final case class Example(decision: Decision, values: Seq[BidValue], bid: Option[Call])

object LearnedCalls:
  private val dealer = Seat.Down

  /** The smallest pivot, relative to its starting value, that isn't rounding error. */
  private val minPivot = 1e-12

  private def parseBid(label: String): Option[Call] =
    Option.when(label != "pass")(Call(Suit.values.find(_.symbol == label.head).get, alone = label.endsWith(" alone")))

  /** Reads `runOracleData`'s output, header included. Only positions are recorded, so the dealer is always `Down`. */
  def parse(lines: Iterator[String]): Seq[Example] =
    val cards = Card.all.map(card => card.toString -> card).toMap
    lines
      .drop(1)
      .map(_.split(","))
      .tapEach(row =>
        require(
          row.size == 10 + WinChance.outcomes.size,
          s"${row.size} columns, without the share of each outcome: write the dataset again with runOracleData"
        )
      )
      .toVector
      .groupBy(_(0).toInt)
      .toVector
      .sortBy(_._1)
      .map { (_, rows) =>
        val Array(_, round, position, _, bits, upCard, _*) = rows.head: @unchecked
        val values = rows.map(row =>
          val outcomes = WinChance.outcomes.zip(row.drop(10).map(_.toDouble)).toMap
          BidValue(parseBid(row(6)), row(7).toDouble, row(8).toDouble, outcomes)
        )
        val seat = dealer.offset(position.toInt)
        Example(
          Decision(seat, dealer, Cards.fromBits(bits.toInt), cards(upCard), round.toInt),
          values,
          parseBid(rows.find(_(9).toBoolean).get(6)),
        )
      }

  def read(path: String): Seq[Example] = parse(Files.readAllLines(Path.of(path)).asScala.iterator)

  /** @return a `LearnedBidder` with the weights `runLearnedFit` wrote to `path` */
  def readWeights(path: String): LearnedBidder = LearnedBidder.fromCsv(Files.readAllLines(Path.of(path)).asScala.toSeq)

  /** Least squares with an L2 penalty of `ridge` on every weight but the first, the intercept. Fails if `ridge` is too
    * small to settle the weights of features that are never set, or that are combinations of others.
    */
  def leastSquares(rows: Seq[(Vector[Double], Double)], ridge: Double): Vector[Double] =
    val size = rows.head._1.size
    val system = Array.tabulate(size, size + 1)((i, j) => if i == j && i > 0 then ridge else 0.0)
    rows.foreach((x, y) =>
      for i <- 0 until size if x(i) != 0 do
        for j <- 0 until size do system(i)(j) += x(i) * x(j)
        system(i)(size) += x(i) * y
    )
    solve(system)

  /** Gauss-Jordan elimination on an augmented matrix, which it overwrites. The normal equations are symmetric and
    * positive semidefinite, so it needs no pivoting, and a pivot that vanishes means they have no single solution.
    */
  private def solve(system: Array[Array[Double]]): Vector[Double] =
    val size = system.length
    val diagonal = system.indices.map(i => system(i)(i))
    for column <- 0 until size do
      val pivotRow = system(column)
      require(
        pivotRow(column) > minPivot * diagonal(column),
        s"feature $column is never set or repeats others, so the fit needs a larger ridge"
      )
      for row <- 0 until size if row != column do
        val factor = system(row)(column) / pivotRow(column)
        for j <- column to size do system(row)(j) -= factor * pivotRow(j)
    Vector.tabulate(size)(i => system(i)(size) / system(i)(i))

  def fit(examples: Seq[Example], ridge: Double): LearnedBidder =
    val rows =
      for
        example <- examples
        value <- example.values
      yield LearnedBidder.Key.of(example.decision, value.bid) ->
        (BidFeatures(example.decision, value.bid), value.mean)
    LearnedBidder(rows.groupMap(_._1)(_._2).par.mapValues(leastSquares(_, ridge)).seq.toMap)

  /** Moves `bidder`'s predictions by the change in value from `before` to `after`, which hold the same decisions simulated
    * under different conditions. Pairing them cancels what the models can't explain, so it needs far fewer decisions
    * than a new fit.
    */
  def adjust(bidder: LearnedBidder, before: Seq[Example], after: Seq[Example], ridge: Double): LearnedBidder =
    def options(examples: Seq[Example]) = examples.map(example => (example.decision, example.values.map(_.bid)))
    require(options(before) == options(after), "the datasets don't hold the same decisions")
    val changes = before.zip(after).map((from, to) =>
      to.copy(values = from.values.zip(to.values).map((old, value) => value.copy(mean = value.mean - old.mean)))
    )
    val shifts = fit(changes, ridge).models
    LearnedBidder(bidder.models.map((key, weights) =>
      key -> shifts.get(key).fold(weights)(weights.zip(_).map(_ + _))
    ))

  /** `bidder`'s mean points per hand over `other`, and its game win rate, with each seeded deal played both ways. */
  def headToHead(bidder: Bidder, other: Bidder, player: Player, games: Int, seed: Long): (Double, Double) =
    val result =
      Tournament.headToHead(Composite("bidder", bidder, player), Composite("other", other, player), games, seed)
    (result.pointsPerHand, result.gameWins)

/** Fits `LearnedBidder` to `runOracleData`'s output, writes its weights, and compares its bids with the best simulated
  * ones on a held-out dataset: `runLearnedFit <train.csv> <test.csv> <weights.csv> [ridge=1]`.
  */
@main
def runLearnedFit(args: String*): Unit =
  val (train, test) = (LearnedCalls.read(args(0)), LearnedCalls.read(args(1)))
  val ridge = args.lift(3).fold(1.0)(_.toDouble)
  def compare(bids: Seq[Option[Call]]) = SimulatedCalls.compare(test.map(_.values), bids)
  def row(name: String, bids: Seq[Option[Call]]) =
    val (agree, regret) = compare(bids)
    println(f"| $name | ${100 * agree}%.1f%% | $regret%.4f |")
  println("| bidder | picks the best simulated bid | regret per decision |")
  println("| --- | ---: | ---: |")
  row("the bidder simulated with", test.map(_.bid))
  Seq(8, 4, 2, 1).foreach(fraction =>
    val examples = train.take(train.size / fraction)
    val bidder = LearnedCalls.fit(examples, ridge)
    row(s"LearnedBidder, ${examples.size} decisions", test.map(example => bidder.best(example.decision)))
    if fraction == 1 then Files.write(Path.of(args(2)), bidder.toCsv.asJava)
  )

/** Adjusts a `LearnedBidder` from one of `runOracleData`'s datasets to another of the same decisions, and writes the new
  * weights. Compares the bidders on the second dataset, always on the quarter of the decisions they weren't fitted to:
  * `runAdjustedFit <weights.csv> <before.csv> <after.csv> <out.csv> [ridge=1]`.
  */
@main
def runAdjustedFit(args: String*): Unit =
  val bidder = LearnedCalls.readWeights(args(0))
  val (before, after) = (LearnedCalls.read(args(1)), LearnedCalls.read(args(2)))
  val ridge = args.lift(4).fold(1.0)(_.toDouble)
  val folds = after.indices.grouped((after.size + 3) / 4).toSeq
  def row(name: String, fitTo: Seq[Int] => LearnedBidder) =
    val bids = folds.flatMap { fold =>
      val fitted = fitTo(after.indices.filterNot(fold.contains))
      fold.map(i => fitted.best(after(i).decision))
    }
    val (agree, regret) = SimulatedCalls.compare(after.map(_.values), bids)
    println(f"| $name | ${100 * agree}%.1f%% | $regret%.4f |")
  println("| bidder | picks the best simulated bid | regret per decision |")
  println("| --- | ---: | ---: |")
  row(args(0), _ => bidder)
  row("adjusted", train => LearnedCalls.adjust(bidder, train.map(before), train.map(after), ridge))
  row(
    "fitted to the second dataset alone",
    train => LearnedBidder(bidder.models ++ LearnedCalls.fit(train.map(after), ridge).models)
  )
  Files.write(Path.of(args(3)), LearnedCalls.adjust(bidder, before, after, ridge).toCsv.asJava)

/** Plays `LearnedBidder`s with the given weights against each other, with every seat playing tricks like
  * `SimulatedPlayer(playSamples)`, or like `PartnerHighLow` if that's 0:
  * `runWeightsMatch <weights.csv> <other.csv> [games=50000] [seed=1] [playSamples=0]`.
  */
@main
def runWeightsMatch(args: String*): Unit =
  val (bidder, other) = (LearnedCalls.readWeights(args(0)), LearnedCalls.readWeights(args(1)))
  val games = args.lift(2).fold(50000)(_.toInt)
  val player = SimulatedPlayer.orPartnerHighLow(args.lift(4).fold(0)(_.toInt))
  val rate = ScoreAwareCalls.winRate(bidder, other, player, games, args.lift(3).fold(1L)(_.toLong))
  println(
    f"${args(0)} vs ${args(1)}: ${100 * rate}%.2f%% ±${100 * math.sqrt(0.25 / (2 * games))}%.2f%% of ${2 * games} games"
  )

/** Plays `LearnedBidder.fitted` against the other bidders with PartnerHighLow, and against `RuleBidder.tuned` with
  * each trick-play strategy: `runLearnedMatch [games=10000] [oracleGames=1000] [seed=1]`.
  */
@main
def runLearnedMatch(args: String*): Unit =
  val games = args.lift(0).fold(10000)(_.toInt)
  val oracleGames = args.lift(1).fold(1000)(_.toInt)
  val seed = args.lift(2).fold(1L)(_.toLong)
  def row(name: String, other: Bidder, player: Player, games: Int) =
    val (points, wins) = LearnedCalls.headToHead(LearnedBidder.fitted, other, player, games, seed)
    println(f"| $name | ${2 * games} | $points%+.3f | ${100 * wins}%.1f%% |")
  def header(name: String) =
    println(s"| $name | games | points per hand | game wins |")
    println("| --- | ---: | ---: | ---: |")
  header("LearnedBidder against")
  row("StuckDealer", StuckDealer, PartnerHighLow, games)
  row("RuleBidder.tuned", RuleBidder.tuned, PartnerHighLow, games)
  row("OracleBidder(100)", OracleBidder(100), PartnerHighLow, oracleGames)
  println()
  header("against RuleBidder.tuned, both playing")
  Strategies.all.foreach(player => row(player.name, RuleBidder.tuned, player, games))

/** Plays the bidders against each other with every seat playing tricks like `SimulatedPlayer(playSamples)`, or like
  * `PartnerHighLow` if that's 0: `runBidderMatch [games=2000] [playSamples=20] [seed=1]`.
  */
@main
def runBidderMatch(args: String*): Unit =
  val games = args.lift(0).fold(2000)(_.toInt)
  val player = SimulatedPlayer.orPartnerHighLow(args.lift(1).fold(20)(_.toInt))
  val seed = args.lift(2).fold(1L)(_.toLong)
  val chunks = 50
  val sizes = Tournament.chunks(games, chunks)
  println("| bidder | against | games | points per hand | game wins |")
  println("| --- | --- | ---: | ---: | ---: |")
  Seq[(String, Bidder, String, Bidder)](
    ("RuleBidder.tuned", RuleBidder.tuned, "StuckDealer", StuckDealer),
    ("LearnedBidder", LearnedBidder.fitted, "RuleBidder.tuned", RuleBidder.tuned),
    ("ScoreAwareBidder", ScoreAwareBidder.fitted, "LearnedBidder", LearnedBidder.fitted),
  ).foreach { (name, bidder, otherName, other) =>
    val results = sizes.zipWithIndex.par
      .map((size, i) => (size, LearnedCalls.headToHead(bidder, other, player, size, seed * chunks + i)))
      .seq
    def mean(f: ((Double, Double)) => Double) = results.map((size, result) => size * f(result)).sum / games
    println(f"| $name | $otherName | ${2 * games} | ${mean(_._1)}%+.3f | ${100 * mean(_._2)}%.1f%% |")
  }
