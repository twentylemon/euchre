package org.lemon.euchre

import org.lemon.euchre.strategies.*

import scala.collection.parallel.CollectionConverters.*
import scala.util.Random

/** The points of the bidder's team and of the other. */
final case class Score(us: Int, them: Int):
  /** @param points what a hand was worth to us, negative if they scored */
  def after(points: Int): Score = if points > 0 then copy(us = us + points) else copy(them = them - points)

object Score:
  val start: Score = Score(0, 0)

/** Each team's chance of winning the game, if every hand's points follow the same distribution whatever the score.
  *
  * @param dealing the chance of each number of points to the dealing team, negative when the other team scores
  */
final class WinChance(dealing: Map[Int, Double]):
  private val target = Game.winningScore

  /** Indexed by our points, their points, and 1 if we deal the next hand or 0 if they do. */
  private val table = Array.ofDim[Double](target, target, 2)
  for
    total <- 2 * (target - 1) to 0 by -1
    us <- math.max(0, total - target + 1) to math.min(total, target - 1)
    weDeal <- Seq(true, false)
  do
    val score = Score(us, total - us)
    table(score.us)(score.them)(if weDeal then 1 else 0) =
      dealing.map((points, chance) => chance * apply(score.after(if weDeal then points else -points), !weDeal)).sum

  /** @return our chance of winning from `score`, before the next hand is dealt */
  def apply(score: Score, weDeal: Boolean): Double =
    if score.us >= target then 1
    else if score.them >= target then 0
    else table(score.us)(score.them)(if weDeal then 1 else 0)

  /** @return our chance of winning from `score` if this hand's points fall like `outcomes` */
  def expected(outcomes: Map[Int, Double], score: Score, weDeal: Boolean): Double =
    outcomes.iterator.map((points, chance) => chance * apply(score.after(points), !weDeal)).sum

object WinChance:
  /** Every number of points a hand can be worth to a team. */
  val outcomes: Seq[Int] = Seq(-4, -2, -1, 1, 2, 4)

  /** @return how often a hand is worth each number of points to the dealing team */
  def dealing(hands: Seq[HandResult]): Map[Int, Double] =
    val counts = hands.groupMapReduce(hand => SimulatedCalls.points(hand, hand.dealer.team))(_ => 1)(_ + _)
    outcomes.map(points => points -> counts.getOrElse(points, 0).toDouble / hands.size).toMap

  /** With `LearnedBidder.fitted` and `RulePlayer` at every seat, from `runWinChance 100000 1 rules`. */
  val selfPlay: WinChance =
    WinChance(Map(-4 -> 0.0138, -2 -> 0.1661, -1 -> 0.1428, 1 -> 0.4855, 2 -> 0.1166, 4 -> 0.0752))

/** Prints how often a hand is worth each number of points to the dealing team, with `LearnedBidder.fitted` at every
  * seat, and the win chances that follow. Every seat plays tricks like `play`, as in `CardPlay.named`:
  * `runWinChance [games=100000] [seed=1] [play=0]`.
  */
@main
def runWinChance(args: String*): Unit =
  val games = args.lift(0).fold(100000)(_.toInt)
  val seed = args.lift(1).fold(1L)(_.toLong)
  val player = Composite("learned", LearnedBidder.fitted, CardPlay.named(args.lift(2).getOrElse("0")))
  val chunks = 100
  val hands = Tournament.chunks(games, chunks).zipWithIndex.par
    .flatMap((size, chunk) =>
      val game = Game(Seat.values.map(_ -> player).toMap, Random(seed * chunks + chunk))
      Seq.fill(size)(game.playGame()).flatMap(_.hands)
    )
    .seq
  val dealing = WinChance.dealing(hands)
  println(s"${hands.size} hands")
  println(WinChance.outcomes.map(points => f"$points -> ${dealing(points)}%.4f").mkString("Map(", ", ", ")"))
  val chance = WinChance(dealing)
  println(("dealing, us \\ them" +: (0 until Game.winningScore)).mkString("| ", " | ", " |"))
  println("| ---: " * (Game.winningScore + 1) + "|")
  for us <- 0 until Game.winningScore do
    val row = (0 until Game.winningScore).map(them => f"${100 * chance(Score(us, them), weDeal = true)}%.0f")
    println((us +: row).mkString("| ", " | ", " |"))
