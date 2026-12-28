package org.lemon.euchre

import org.lemon.euchre.Generators.{*, given}
import org.lemon.euchre.strategies.*
import org.scalacheck.*
import org.scalacheck.Arbitrary.*
import org.scalacheck.Prop.*

import scala.util.Random

class ScoreAwareCallsTest extends UnitTest:

  private val fitted = ScoreAwareBidder.fitted

  private val scores =
    for
      us <- Gen.choose(0, 9)
      them <- Gen.choose(0, 9)
    yield Score(us, them)

  private val distributions = Gen.listOfN(6, Gen.choose(0.01, 1.0)).map(weights =>
    WinChance.outcomes.zip(weights.map(_ / weights.sum)).toMap
  )

  test("a hand's points go to the side that scored them") {
    Score(3, 5).after(4) shouldBe Score(7, 5)
    Score(3, 5).after(-2) shouldBe Score(3, 7)
  }

  test("a team at ten has won") {
    for weDeal <- Seq(true, false) do
      WinChance.selfPlay(Score(10, 9), weDeal) shouldBe 1
      WinChance.selfPlay(Score(13, 0), weDeal) shouldBe 1
      WinChance.selfPlay(Score(9, 10), weDeal) shouldBe 0
  }

  test("one of the teams wins") {
    check(forAll(distributions, scores, arbitrary[Boolean]) { (dealing, score, weDeal) =>
      val chance = WinChance(dealing)
      math.abs(chance(score, weDeal) + chance(Score(score.them, score.us), !weDeal) - 1) < 1e-9
    })
  }

  test("a win chance is the expected win chance after the next hand") {
    check(forAll(distributions, scores) { (dealing, score) =>
      val chance = WinChance(dealing)
      val defending = dealing.map((points, share) => -points -> share)
      math.abs(chance(score, weDeal = true) - chance.expected(dealing, score, weDeal = true)) < 1e-9 &&
      math.abs(chance(score, weDeal = false) - chance.expected(defending, score, weDeal = false)) < 1e-9
    })
  }

  test("points help and the other team's points hurt") {
    check(forAll(distributions, scores, arbitrary[Boolean]) { (dealing, score, weDeal) =>
      val chance = WinChance(dealing)
      chance(score.after(1), weDeal) > chance(score, weDeal) && chance(score.after(-1), weDeal) < chance(score, weDeal)
    })
  }

  test("if the dealer always scores one, the first to deal wins from level") {
    val chance = WinChance(Map(1 -> 1.0))
    for points <- 0 to 9 do
      chance(Score(points, points), weDeal = true) shouldBe 1
      chance(Score(points, points), weDeal = false) shouldBe 0
    chance(Score(8, 9), weDeal = true) shouldBe 0
  }

  test("win chances match simulated games") {
    val dealing = Map(-4 -> 0.05, -2 -> 0.15, -1 -> 0.1, 1 -> 0.4, 2 -> 0.2, 4 -> 0.1)
    val rng = Random(1)
    def wins(score: Score, weDeal: Boolean): Boolean =
      if score.us >= 10 || score.them >= 10 then score.us >= 10
      else
        val roll = rng.nextDouble()
        val points = dealing.keys.toSeq.zip(dealing.values.scanLeft(0.0)(_ + _).tail).find(roll < _._2).fold(1)(_._1)
        wins(score.after(if weDeal then points else -points), !weDeal)
    val rate = Seq.fill(40000)(wins(Score(4, 6), weDeal = true)).count(identity) / 40000.0
    WinChance(dealing)(Score(4, 6), weDeal = true) shouldBe rate +- 0.01
  }

  test("dealing counts each hand's points from the dealer's side") {
    val player = Composite("learned", LearnedBidder.fitted, PartnerHighLow)
    val hands = Game(Seat.values.map(_ -> player).toMap, Random(1)).playGame().hands
    val dealing = WinChance.dealing(hands)
    dealing.values.sum shouldBe 1.0 +- 1e-9
    val net = hands.map(hand => if hand.scoringTeam == hand.dealer.team then hand.points else -hand.points).sum
    dealing.map(_ * _).sum * hands.size shouldBe net.toDouble +- 1e-6
  }

  test("the self-play win chances are close to a fresh sample's") {
    val player = Composite("learned", LearnedBidder.fitted, RulePlayer())
    val game = Game(Seat.values.map(_ -> player).toMap, Random(99))
    val sample = WinChance(WinChance.dealing(Seq.fill(2000)(game.playGame()).flatMap(_.hands)))
    for score <- ScoreAwareCalls.reportScores do
      WinChance.selfPlay(score, weDeal = true) shouldBe sample(score, weDeal = true) +- 0.02
  }

  test("runWinChance measures the chosen card play, PartnerHighLow by default") {
    def report(play: String*) =
      val out = java.io.ByteArrayOutputStream()
      Console.withOut(out)(runWinChance((Seq("5", "3") ++ play)*))
      out.toString
    report() shouldBe report("0")
    report("rules") should not be report("0")
  }

  test("runScoreAwareMatch plays every match with the chosen card play") {
    def rates(games: Int, oracleGames: Int, play: String*) =
      val out = java.io.ByteArrayOutputStream()
      Console.withOut(out)(runScoreAwareMatch((Seq(s"$games", s"$oracleGames", "1") ++ play)*))
      out.toString.linesIterator.drop(2).map(_.split('|')(3).trim).toSeq
    val byPlay = Seq("0" -> PartnerHighLow, "rules" -> RulePlayer()).map { (play, player) =>
      val oracle = OracleBidder(100, player = player)
      val matches = Seq(
        (fitted, LearnedBidder.fitted, 20),
        (fitted, RuleBidder.tuned, 20),
        (LearnedBidder.fitted, RuleBidder.tuned, 20),
        (oracle.copy(scoreAware = true), oracle, 1)
      )
      val expected = matches.map((bidder, other, games) =>
        f"${100 * ScoreAwareCalls.winRate(bidder, other, player, games, 1)}%.2f%%"
      )
      rates(20, 1, play) shouldBe expected
      expected
    }
    byPlay.transpose.last.distinct should have size 2
    rates(20, 0) shouldBe byPlay.head.init
  }

  test("predicted chances sum to one, and their mean is LearnedBidder's prediction") {
    check(forAll(decisions)(decision =>
      decision.options.forall { bid =>
        val outcomes = fitted.predict(decision, bid)
        outcomes.keySet == WinChance.outcomes.toSet && math.abs(outcomes.values.sum - 1) < 1e-6 &&
        math.abs(outcomes.map(_ * _).sum - LearnedBidder.fitted.predict(decision, bid)) < 0.01
      }
    ))
  }

  test("the bid has the best expected win chance of the sensible options, in every round and seat") {
    check(forAll(decisions, scores) { (decision, score) =>
      val view = BidView(decision.seat, decision.dealer, decision.hand, decision.upCard, Random(0), score)
      val bid =
        if decision.round == 1 then fitted.orderUp(view)
        else if decision.seat == decision.dealer then Some(fitted.stickTrump(view))
        else fitted.callTrump(view)
      val weDeal = decision.seat.team == decision.dealer.team
      def chance(bid: Option[Call]) = WinChance.selfPlay.expected(fitted.predict(decision, bid), score, weDeal)
      val options = BidFeatures.sensibleOptions(decision)
      options.contains(bid) && options.forall(chance(_) <= chance(bid))
    })
  }

  test("a lone call always holds a trump, however good its predicted chances") {
    val lonely = ScoreAwareBidder(modelKeys.map(key =>
      val sure = if key.kind == SimulatedCalls.Kind.Alone then 4 else -4
      key -> WinChance.outcomes.map(points =>
        val size = BidFeatures.names(key.round, key.kind).size
        points -> ((if points == sure then 1.0 else 0.0) +: Vector.fill(size - 1)(0.0))
      ).toMap
    ).toMap)
    check(forAll(decisions, scores)((decision, score) =>
      lonely.best(decision, score).filter(_.alone).forall(call =>
        BidFeatures.callingHand(decision).filter(_.isTrump(call.trump)).nonEmpty
      )
    ))
  }

  test("the fitted weights cover every kind of bid, and survive a round trip") {
    fitted.models.keySet shouldBe modelKeys.toSet
    ScoreAwareBidder.fromCsv(fitted.toCsv).models shouldBe fitted.models
    ScoreAwareBidder.fromCsv(fitted.toCsv.reverse).models shouldBe fitted.models
  }

  test("the bidder bids legally and discards like RuleBidder") {
    val strategy = Composite("aware", fitted, PartnerHighLow)
    check(
      forAll(arbitrary[Long]) { seed =>
        val hands = Game(Seat.values.map(_ -> strategy).toMap, Random(seed)).playGame().hands
        hands.forall { hand =>
          val withUpCard = hand.dealt(hand.dealer) + hand.upCard
          val view = BidView(hand.dealer, hand.dealer, withUpCard, hand.upCard, Random(0))
          fitted.discard(view, hand.upCard.suit) == RuleBidder.discard(withUpCard, hand.upCard.suit)
        }
      },
      minSuccessful(100)
    )
  }

  test("fit recovers a bidder from its own predictions") {
    val examples = SimulatedCalls.sampleDecisions(1500, StuckDealer, Random(1)).map((decision, bid) =>
      Example(decision, decision.options.map(option => BidValue(option, 0, 0, fitted.predict(decision, option))), bid)
    )
    val refitted = ScoreAwareCalls.fit(examples, 1e-6)
    val errors =
      for
        example <- examples
        value <- example.values
        (points, chance) <- refitted.predict(example.decision, value.bid)
      yield math.abs(chance - value.outcomes(points))
    refitted.models.keySet shouldBe modelKeys.toSet
    errors.max should be < 0.01
  }

  test("regret is the win chance given up against the best bid") {
    val decision = Decision(Seat.Left, Seat.Down, cards("9♠ T♠ A♥ 9♦ K♦"), parse("J♠"), 1)
    val call = Some(Call(Suit.Spades))
    val example =
      Example(decision, Seq(BidValue(None, 0, 0, Map(-1 -> 1.0)), BidValue(call, 0, 0, Map(1 -> 1.0))), None)
    ScoreAwareCalls.regret(Seq(example), Score(9, 9))(_ => None) shouldBe 1.0
    ScoreAwareCalls.regret(Seq(example, example), Score(9, 9))(_ => call) shouldBe 0.0
    ScoreAwareCalls.regret(Seq(example), Score(9, 8))(_ => None) shouldBe
      1 - WinChance.selfPlay(Score(9, 9), weDeal = true) +- 1e-9
  }

  test("chunks are near-equal, and add up to every game") {
    check(forAll(Gen.choose(1, 500), Gen.choose(1, 60)) { (games, count) =>
      val sizes = Tournament.chunks(games, count)
      sizes.sum == games && sizes.size == math.min(games, count) && sizes.min > 0 && sizes.max - sizes.min <= 1
    })
    an[IllegalArgumentException] should be thrownBy Tournament.chunks(0, 50)
  }

  test("win rates count every game, however few") {
    for games <- Seq(1, 7, 60) do
      val wins = 2 * games * ScoreAwareCalls.winRate(fitted, StuckDealer, PartnerHighLow, games, 1)
      wins shouldBe math.round(wins).toDouble +- 1e-6
      wins should (be > 0.0 and be <= 2.0 * games)
  }

  test("win rates are even against itself and complementary") {
    ScoreAwareCalls.winRate(fitted, fitted, PartnerHighLow, 100, 1) shouldBe 0.5
    val ahead = ScoreAwareCalls.winRate(fitted, StuckDealer, PartnerHighLow, 100, 1)
    ahead should be > 0.6
    ahead + ScoreAwareCalls.winRate(StuckDealer, fitted, PartnerHighLow, 100, 1) shouldBe 1.0 +- 1e-9
  }
