package org.lemon.euchre

import org.lemon.euchre.strategies.*

import scala.collection.parallel.CollectionConverters.*

/** @param pointsPerHand a strategy's net points per hand, negative if the other scored more
  * @param gameWins the share of games it won
  */
final case class HeadToHead(pointsPerHand: Double, gameWins: Double):
  def flipped: HeadToHead = HeadToHead(-pointsPerHand, 1 - gameWins)

/** Every trick player against every other, all bidding alike.
  *
  * @param results how each pair's first player did against its second, for every ordered pair
  */
final case class Standings(players: Seq[String], results: Map[(String, String), HeadToHead]):
  /** @return `player`'s mean share of games won over every opponent */
  def average(player: String): Double =
    val opponents = players.filter(_ != player)
    opponents.map(results(player, _).gameWins).sum / opponents.size

  def ranking: Seq[String] = players.sortBy(-average(_))

  /** @return a Markdown table of the row's game win % against each column, best average first */
  def table: String =
    def row(cells: Seq[String]) = cells.mkString("| ", " | ", " |")
    def percent(rate: Double) = f"${100 * rate}%.1f"
    val body = ranking.map(player =>
      val cells = ranking.map(other => if other == player then "" else percent(results(player, other).gameWins))
      row(player +: percent(average(player)) +: cells)
    )
    (row("game win %" +: "average" +: ranking) +: row("---" +: ranking.map(_ => "---:") :+ "---:") +: body)
      .mkString("\n")

object CallingTournament:
  val bidders: Seq[(String, Bidder)] =
    Seq("stuck" -> StuckDealer, "rule" -> RuleBidder.tuned, "aware" -> ScoreAwareBidder.fitted)

  /** Plays `games` seeded games from each side, so both strategies get the same deals. */
  def headToHead(strategy: Strategy, other: Strategy, games: Int, seed: Long): HeadToHead =
    val sides = Seq(
      Tournament.run(Matchup(strategy, other, games), seed) -> Team.UpDown,
      Tournament.run(Matchup(other, strategy, games), seed) -> Team.LeftRight,
    )
    val margin = sides.map((result, team) => result.totalScore(team) - result.totalScore(team.other)).sum
    val hands = sides.map(_._1.games.map(_.hands.size).sum).sum
    HeadToHead(margin.toDouble / hands, sides.map(_.gameWins(_)).sum.toDouble / (2 * games))

  def play(players: Seq[Strategy], bidder: Bidder, games: Int, seed: Long): Standings =
    val entrants = players.map(player => Composite(player.name, bidder, player))
    val results = entrants.combinations(2).toSeq.par
      .flatMap { case Seq(first, second) =>
        val result = headToHead(first, second, games, seed)
        Seq((first.name, second.name) -> result, (second.name, first.name) -> result.flipped)
      }
      .seq
      .toMap
    Standings(players.map(_.name), results)

/** Plays the paper's strategies against each other with both teams bidding alike:
  * `runCallingTournament [games=5000] [seed=1] [bidder=all|stuck|rule|aware] [player,player,...]`.
  */
@main
def runCallingTournament(args: String*): Unit =
  val games = args.lift(0).fold(5000)(_.toInt)
  val seed = args.lift(1).fold(1L)(_.toLong)
  val name = args.lift(2).getOrElse("all")
  val players = args.lift(3).fold(Strategies.all)(_.split(",").toSeq.map(Strategies.named))
  val chosen = CallingTournament.bidders.filter((bidder, _) => name == "all" || name == bidder)
  require(chosen.nonEmpty, s"unknown bidder $name, expected all, stuck, rule or aware")
  println(f"${2 * games} games a pair, standard error ${100 * math.sqrt(0.25 / (2 * games))}%.1f points\n")
  chosen.foreach((bidder, bids) =>
    println(s"$bidder bidding\n\n${CallingTournament.play(players, bids, games, seed).table}\n")
  )
