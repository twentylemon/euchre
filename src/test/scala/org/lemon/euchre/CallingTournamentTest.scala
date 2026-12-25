package org.lemon.euchre

import org.lemon.euchre.strategies.*
import org.scalacheck.*
import org.scalacheck.Arbitrary.*
import org.scalacheck.Prop.*

class CallingTournamentTest extends UnitTest:

  private val rows = Seq(
    ("A", "B") -> HeadToHead(0.5, 0.6),
    ("A", "C") -> HeadToHead(-0.5, 0.3),
    ("B", "C") -> HeadToHead(0.0, 0.5),
  )
  private val standings =
    Standings(Seq("A", "B", "C"), rows.flatMap { case ((a, b), r) => Seq((a, b) -> r, (b, a) -> r.flipped) }.toMap)

  test("a strategy is even against itself, and flipping a result swaps the sides") {
    check(
      forAll(arbitrary[Long]) { seed =>
        val (first, second) = (Composite("a", RuleBidder.tuned, High), Composite("b", RuleBidder.tuned, Low))
        val result = CallingTournament.headToHead(first, second, 5, seed)
        val other = CallingTournament.headToHead(second, first, 5, seed).flipped
        CallingTournament.headToHead(first, first, 5, seed) == HeadToHead(0, 0.5) &&
        math.abs(result.gameWins - other.gameWins) < 1e-9 &&
        math.abs(result.pointsPerHand - other.pointsPerHand) < 1e-9
      },
      minSuccessful(30)
    )
  }

  test("head to head favours the first strategy when it's better") {
    val (good, bad) = (Composite("good", StuckDealer, PartnerHighLow), Composite("bad", StuckDealer, Low))
    val result = CallingTournament.headToHead(good, bad, 200, 1)
    result.gameWins should be > 0.8
    result.pointsPerHand should be > 0.0
  }

  test("average is over the opponents, and ranks the players") {
    standings.average("A") shouldBe 0.45 +- 1e-9
    standings.average("B") shouldBe 0.45 +- 1e-9
    standings.average("C") shouldBe 0.6 +- 1e-9
    standings.ranking.head shouldBe "C"
  }

  test("the table has the best average first, and blanks against itself") {
    val lines = Standings(Seq("A", "B"), standings.results).table.linesIterator.toSeq
    lines shouldBe Seq(
      "| game win % | average | A | B |",
      "| --- | ---: | ---: | ---: |",
      "| A | 60.0 |  | 60.0 |",
      "| B | 40.0 | 40.0 |  |",
    )
  }

  test("play pairs every player with every other, using the given bidder for both") {
    val players = Seq(Low, High, PartnerHighLow)
    val played = CallingTournament.play(players, RuleBidder.tuned, 20, 3)
    played.players shouldBe players.map(_.name)
    val pairs = for a <- players; b <- players if a != b yield (a.name, b.name)
    played.results.keySet shouldBe pairs.toSet
    for a <- players; b <- players if a != b do
      val expected = CallingTournament
        .headToHead(Composite("a", RuleBidder.tuned, a), Composite("b", RuleBidder.tuned, b), 20, 3)
      val result = played.results(a.name, b.name)
      result.gameWins shouldBe expected.gameWins +- 1e-9
      result.pointsPerHand shouldBe expected.pointsPerHand +- 1e-9
  }
