package org.lemon.euchre

import org.lemon.euchre.strategies.*

object PlayRules:
  /** `RulePlayer` without each of its rules. */
  val without: Seq[(String, RulePlayer)] = Seq(
    "the calling team leading trump" -> RulePlayer(drawTrump = false),
    "saving trump when leading" -> RulePlayer(saveTrump = false),
    "playing aces on partner's tricks" -> RulePlayer(playAces = false),
    "winning cheaply" -> RulePlayer(winCheaply = false),
    "making voids" -> RulePlayer(makeVoids = false),
  )

/** Plays `RulePlayer` against `PartnerHighLow`, `CardCounting` and itself without each rule: `runPlayRules
  * [deals=50000] [games=5000] [seed=1] [samples=0] [simulatedDeals=5000]`. Unless `samples` is 0, also plays it against
  * `SimulatedPlayer(samples)`, which expects everyone to play like `PartnerHighLow`, and against one that expects them
  * to play by the rules. Those use `simulatedDeals`, and a tenth as many games. Every pairing plays its games from both
  * sides, and every seat bids like `RuleBidder.tuned`.
  */
@main
def runPlayRules(args: String*): Unit =
  val deals = args.lift(0).fold(50000)(_.toInt)
  val games = args.lift(1).fold(5000)(_.toInt)
  val seed = args.lift(2).fold(1L)(_.toLong)
  val samples = args.lift(3).fold(0)(_.toInt)
  val simulatedDeals = args.lift(4).fold(5000)(_.toInt)
  val rules = RulePlayer()
  val bidder = RuleBidder.tuned
  println("| player | against | deals | points gained per hand | standard error | games | game wins |")
  println("| --- | --- | ---: | ---: | ---: | ---: | ---: |")
  def row(name: String, player: Player, otherName: String, other: Player, deals: Int, games: Int): Unit =
    val (gain, error) = CardPlay.compare(player, other, bidder, deals, seed)
    val wins = 100 * CardPlay.gameWins(player, other, bidder, games, seed)
    println(f"| $name | $otherName | $deals | $gain%+.4f | $error%.4f | ${2 * games} | $wins%.1f%% |")
  Seq("PartnerHighLow" -> PartnerHighLow, "CardCounting" -> CardCounting).foreach((name, other) =>
    row("RulePlayer", rules, name, other, deals, games)
  )
  PlayRules.without.foreach((rule, other) => row("RulePlayer", rules, s"itself without $rule", other, deals, games))
  if samples > 0 then
    val simulatedGames = math.max(1, simulatedDeals / 10)
    val simulated = SimulatedPlayer(samples)
    row("RulePlayer", rules, s"SimulatedPlayer($samples)", simulated, simulatedDeals, simulatedGames)
    val better = SimulatedPlayer(samples, rules)
    row(s"SimulatedPlayer($samples, RulePlayer)", better, "RulePlayer", rules, simulatedDeals, simulatedGames)
