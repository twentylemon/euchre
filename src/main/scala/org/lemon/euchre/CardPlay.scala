package org.lemon.euchre

import org.lemon.euchre.strategies.*

import scala.collection.parallel.CollectionConverters.*
import scala.util.Random

object CardPlay:
  /** @return the player a command's `play` argument names: `RulePlayer` for `rules`, `PartnerHighLow` for 0, or
    *   `SimulatedPlayer` with that many samples
    */
  def named(play: String): Player = play match
    case "rules" => RulePlayer()
    case "0" => PartnerHighLow
    case samples => SimulatedPlayer(samples.toInt)

  /** @return what to call the player that `named` gives for `play` */
  def label(play: String): String = play match
    case "rules" => "RulePlayer"
    case "0" => PartnerHighLow.name
    case samples => s"SimulatedPlayer($samples)"

  /** @return a game with `team` playing tricks like `player` and the other team like `other`, all bidding alike */
  def game(player: Player | SightedPlayer, other: Player, team: Team, bidder: Bidder, rng: Random): Game =
    val strategies = Seat.values.map(seat =>
      val plays = player match
        case player: Player if seat.team == team => player
        case _ => other
      seat -> Composite(s"$seat", bidder, plays)
    ).toMap
    val sighted = player match
      case player: SightedPlayer => Seat.values.filter(_.team == team).map(_ -> player).toMap
      case _ => Map.empty
    Game(strategies, rng, sighted)

  /** Plays each random deal twice, with `player` on either team against `other`. Every seat bids like `bidder`, which
    * must bid the same each time it sees the same cards, so only the card play differs.
    *
    * @return the mean points `player` gains on `other` per hand, and its standard error
    */
  def compare(player: Player | SightedPlayer, other: Player, bidder: Bidder, deals: Int, seed: Long): (Double, Double) =
    val rng = Random(seed)
    val setups =
      Seq.fill(deals)((rng.shuffle(Card.all), Seat.fromOrdinal(rng.nextInt(Seat.values.size)), rng.nextLong()))
    val gains = setups.par.map { (deck, dealer, playSeed) =>
      Team.values.map(team =>
        SimulatedCalls.points(game(player, other, team, bidder, Random(playSeed)).playHand(dealer, deck), team)
      ).sum / 2.0
    }.seq
    val mean = gains.sum / deals
    val variance = gains.map(gain => (gain - mean) * (gain - mean)).sum / math.max(1, deals - 1)
    (mean, math.sqrt(variance / deals))

  /** @return the share of `2 * games` full games that `player` wins, half from each side */
  def gameWins(player: Player | SightedPlayer, other: Player, bidder: Bidder, games: Int, seed: Long): Double =
    val chunks = 50
    val wins = Tournament.chunks(games, chunks).zipWithIndex.par.map((size, chunk) =>
      Team.values.map(team =>
        val played = game(player, other, team, bidder, Random(seed * chunks + chunk))
        Seq.fill(size)(played.playGame()).count(_.winner == team)
      ).sum
    ).sum
    wins.toDouble / (2 * games)

/** Plays `SimulatedPlayer`, with and without the bidding, against the paper's best strategies and itself:
  * `runCardPlay [deals=2000] [samples=50] [seed=1] [bidder=rule|aware] [games=500]`. The games are full games against
  * `PartnerHighLow`, from each side.
  */
@main
def runCardPlay(args: String*): Unit =
  val deals = args.lift(0).fold(2000)(_.toInt)
  val samples = args.lift(1).fold(50)(_.toInt)
  val seed = args.lift(2).fold(1L)(_.toLong)
  val bidder = CallingTournament.bidders.toMap.apply(args.lift(3).getOrElse("rule"))
  val games = args.lift(4).fold(500)(_.toInt)
  val blind = SimulatedPlayer(samples)
  val informed = SimulatedPlayer(samples, bidder = Some(bidder))
  println("| player | against | deals | points gained per hand | standard error |")
  println("| --- | --- | ---: | ---: | ---: |")
  Seq[(String, Player, String, Player)](
    ("simulated", blind, "PartnerHighLow", PartnerHighLow),
    ("simulated with the bidding", informed, "PartnerHighLow", PartnerHighLow),
    ("simulated with the bidding", informed, "simulated", blind),
    ("simulated", blind, "Hybrid", Hybrid()),
    ("simulated", blind, "CardCounting", CardCounting),
    ("simulated, assuming HighLow", SimulatedPlayer(samples, HighLow), "PartnerHighLow", PartnerHighLow),
    ("simulated, assuming Random", SimulatedPlayer(samples, RandomStrategy), "PartnerHighLow", PartnerHighLow),
    ("PartnerHighLow", PartnerHighLow, "HighLow", HighLow),
  ).foreach { (name, player, otherName, other) =>
    val (gain, error) = CardPlay.compare(player, other, bidder, deals, seed)
    println(f"| $name | $otherName | $deals | $gain%+.4f | $error%.4f |")
  }
  val sizes = Tournament.chunks(games, 50)
  val wins = sizes.zipWithIndex.par.map((size, i) =>
    val (player, other) = (Composite("simulated", bidder, blind), Composite("other", bidder, PartnerHighLow))
    size * Tournament.headToHead(player, other, size, seed + i).gameWins
  ).sum / games
  println(f"\nsimulated vs PartnerHighLow: ${100 * wins}%.1f%% of ${2 * games} games")
