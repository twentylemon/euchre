package org.lemon.euchre

import org.lemon.euchre.Generators.{*, given}
import org.lemon.euchre.SimulatedCalls.Kind
import org.lemon.euchre.strategies.*
import org.scalacheck.*
import org.scalacheck.Arbitrary.*
import org.scalacheck.Prop.*

import scala.jdk.CollectionConverters.*
import scala.util.Random

class LearnedCallsTest extends UnitTest:

  private val fitted = LearnedBidder.fitted

  private def weightsOf(value: LearnedBidder.Key => Double) =
    LearnedBidder(modelKeys.map(key =>
      key -> (value(key) +: Vector.fill(BidFeatures.names(key.round, key.kind).size - 1)(0.0))
    ).toMap)

  private def features(decision: Decision, bid: Option[Call]) =
    BidFeatures.names(decision.round, SimulatedCalls.kind(bid)).zip(BidFeatures(decision, bid)).toMap

  private def held(position: Int, hand: String, upCard: String, round: Int) =
    Decision(Seat.Down.offset(position), Seat.Down, cards(hand), parse(upCard), round)

  private val spades = Some(Call(Suit.Spades))

  test("every option has a finite value for each distinct feature name") {
    check(forAll(decisions)(decision =>
      decision.options.forall { bid =>
        val names = BidFeatures.names(decision.round, SimulatedCalls.kind(bid))
        val values = BidFeatures(decision, bid)
        names.size == values.size && names.distinct == names && values.forall(_.isFinite) && values.head == 1
      }
    ))
  }

  test("call features describe the hand for the called suit") {
    val call = features(held(1, "J♠ J♣ 9♠ A♥ K♥", "T♠", 1), spades)
    (7 to 13).map(score => call(s"trump $score")) shouldBe Seq(1, 0, 0, 0, 0, 1, 1)
    call("trumps squared") shouldBe 9
    call("off aces") shouldBe 1
    call("off kings") shouldBe 1
    call("voids") shouldBe 2
    call("ruffs") shouldBe 2
    call("both bowers") shouldBe 1
    call("bowers and off aces") shouldBe 2
    call("up card") shouldBe HandStrength.winChance(Suit.Spades, parse("T♠"))
    call("up jack") shouldBe 0
    val strength = RuleBidder.tuned.strength(cards("J♠ J♣ 9♠ A♥ K♥"), Suit.Spades)
    call("strength squared") shouldBe strength * strength +- 1e-9
    call("strength cubed") shouldBe strength * strength * strength +- 1e-9
  }

  test("trump honours aren't off aces or kings, and ruffs need trumps") {
    val call = features(held(1, "A♠ K♠ A♥ Q♥ T♥", "J♠", 1), spades)
    (call("off aces"), call("off kings"), call("up jack")) shouldBe (1, 0, 1)
    val trumpless = features(held(1, "A♥ Q♥ T♥ 9♥ K♥", "9♠", 1), spades)
    (trumpless("voids"), trumpless("ruffs"), trumpless("both bowers")) shouldBe (2, 0, 0)
    features(held(1, "J♠ Q♥ T♥ 9♥ K♥", "9♠", 1), spades)("both bowers") shouldBe 0
  }

  test("the dealer's round one call counts the hand they'd keep") {
    val hand = "9♠ T♠ A♥ 9♦ K♦"
    features(held(4, hand, "J♠", 1), spades)("trump 13") shouldBe 1
    features(held(3, hand, "J♠", 1), spades)("trump 13") shouldBe 0
    features(held(4, hand, "J♠", 1), None)("trump 13") shouldBe 0
  }

  test("round two marks next, and the left bower turned down") {
    val hand = "9♠ T♠ A♥ 9♦ K♦"
    def next(upCard: String, trump: Suit) =
      val call = features(held(1, hand, upCard, 2), Some(Call(trump)))
      (call("next"), call("next with the left bower turned down"))
    next("9♣", Suit.Spades) shouldBe (1, 0)
    next("J♣", Suit.Spades) shouldBe (1, 1)
    next("J♣", Suit.Hearts) shouldBe (0, 0)
  }

  test("pass features describe the other suits") {
    val hand = "J♠ A♠ K♠ 9♥ T♦"
    val strength = RuleBidder.tuned.strength
    val (spadeStrength, clubStrength) =
      (strength(cards(hand), Suit.Spades), strength(cards(hand), Suit.Clubs))
    val first = features(held(1, hand, "9♣", 1), None)
    (first("next strength"), first("best other strength")) shouldBe (spadeStrength, spadeStrength)
    first("best other strength squared") shouldBe spadeStrength * spadeStrength +- 1e-9
    first("trump 12") shouldBe 1
    val second = features(held(1, hand, "9♠", 2), None)
    second("next strength") shouldBe clubStrength
    second("best strength") shouldBe
      Seq(Suit.Hearts, Suit.Diamonds, Suit.Clubs).map(strength(cards(hand), _)).max
    second("best strength squared") shouldBe second("best strength") * second("best strength") +- 1e-9
    second("trumps in turned down suit") shouldBe 3
    features(held(1, hand, "9♣", 2), None)("trumps in turned down suit") shouldBe 1
  }

  test("features and bids don't depend on which seat deals") {
    check(forAll(decisions, arbitrary[Seat]) { (decision, dealer) =>
      val moved = decision.copy(dealer = dealer, seat = dealer.offset(decision.position))
      decision.options.forall(bid => BidFeatures(decision, bid) == BidFeatures(moved, bid)) &&
      fitted.best(decision) == fitted.best(moved)
    })
  }

  test("predict weighs each feature with the model of the bid's own key") {
    val gen =
      for
        decision <- decisions
        bid <- Gen.oneOf(decision.options)
        index <- Gen.choose(0, BidFeatures.names(decision.round, SimulatedCalls.kind(bid)).size - 1)
        weight <- Gen.choose(-2.0, 2.0)
      yield (decision, bid, index, weight)
    check(forAll(gen) { (decision, bid, index, weight) =>
      val key = LearnedBidder.Key(decision.round, decision.position, SimulatedCalls.kind(bid))
      val zero = weightsOf(_ => 0)
      val bidder = LearnedBidder(zero.models.updated(key, zero.models(key).updated(index, weight)))
      math.abs(bidder.predict(decision, bid) - weight * BidFeatures(decision, bid)(index)) < 1e-9
    })
  }

  test("the bidder takes the option with the highest prediction, in every round and seat") {
    check(forAll(decisions, Gen.oneOf(Kind.values.toSeq)) { (decision, favourite) =>
      val bidder = weightsOf(key => if key.kind == favourite then 1 else 0)
      val view = BidView(decision.seat, decision.dealer, decision.hand, decision.upCard, Random(0))
      val bid =
        if decision.round == 1 then bidder.orderUp(view)
        else if decision.seat == decision.dealer then Some(bidder.stickTrump(view))
        else bidder.callTrump(view)
      val sensible = decision.options.filter(_.forall(call =>
        !call.alone || BidFeatures.callingHand(decision).filter(_.isTrump(call.trump)).nonEmpty
      ))
      sensible.contains(bid) &&
      (SimulatedCalls.kind(bid) == favourite || !sensible.map(SimulatedCalls.kind).contains(favourite))
    })
  }

  test("the fitted weights cover every kind of bid, and survive a round trip") {
    fitted.models.keySet shouldBe modelKeys.toSet
    LearnedBidder.fromCsv(fitted.toCsv) shouldBe fitted
    LearnedBidder.fromCsv(fitted.toCsv.reverse) shouldBe fitted
  }

  test("the fitted bidder goes alone with the top five trumps, and passes with nothing") {
    val top = "J♠ J♣ A♠ K♠ Q♠"
    val junk = "9♥ T♥ 9♦ T♦ 9♣"
    for position <- 1 to 4 do
      fitted.best(held(position, top, "9♠", 1)) shouldBe Some(Call(Suit.Spades, alone = true))
      fitted.best(held(position, top, "9♥", 2)) shouldBe Some(Call(Suit.Spades, alone = true))
    for position <- 1 to 3 do fitted.best(held(position, junk, "9♠", 1)) shouldBe None
  }

  test("a lone call always holds a trump, however high its prediction") {
    fitted.best(held(3, "9♠ T♣ K♠ K♥ K♣", "9♥", 2)).exists(_.alone) shouldBe false
    val lonely = weightsOf(key => if key.kind == Kind.Alone then 1 else 0)
    check(forAll(decisions, Gen.oneOf(fitted, lonely)) { (decision, bidder) =>
      val pickedUp = decision.round == 1 && decision.seat == decision.dealer
      bidder.best(decision).filter(_.alone).forall(call =>
        pickedUp || decision.hand.filter(_.isTrump(call.trump)).nonEmpty
      )
    })
  }

  test("the fitted bidder bids legally and discards to keep what it counted") {
    val strategy = Composite("learned", fitted, PartnerHighLow)
    check(forAll(arbitrary[Long], arbitrary[Seat]) { (seed, dealer) =>
      val deck = Random(seed).shuffle(Card.all)
      val hand = Game(Seat.values.map(_ -> strategy).toMap, Random(seed)).playHand(dealer, deck)
      val withUpCard = hand.dealt(dealer) + hand.upCard
      val view = BidView(dealer, dealer, withUpCard, hand.upCard, Random(0))
      hand.tricks.values.sum == Game.handSize &&
      withUpCard - fitted.discard(view, hand.upCard.suit) == RuleBidder.pickUp(hand.dealt(dealer), hand.upCard)
    })
  }

  private val weightVectors = Gen.listOfN(4, Gen.choose(-3.0, 3.0)).map(_.toVector)

  private def samples(weights: Vector[Double], seed: Long, shift: Double = 0) =
    val rng = Random(seed)
    Seq.fill(40) {
      val x = 1.0 +: Vector.fill(3)(rng.nextGaussian())
      x -> (x.zip(weights).map(_ * _).sum + shift)
    }

  test("least squares recovers the weights of a linear function") {
    check(forAll(weightVectors, arbitrary[Long]) { (weights, seed) =>
      LearnedCalls.leastSquares(samples(weights, seed), 0).zip(weights).forall((a, b) => math.abs(a - b) < 1e-6)
    })
  }

  test("a ridge shrinks every weight but the intercept") {
    check(forAll(weightVectors, arbitrary[Long]) { (weights, seed) =>
      val rows = samples(weights, seed)
      def norm(fit: Vector[Double]) = fit.tail.map(weight => weight * weight).sum
      val shifted = LearnedCalls.leastSquares(samples(weights, seed, shift = 100), 10)
      val fit = LearnedCalls.leastSquares(rows, 10)
      norm(fit) < norm(LearnedCalls.leastSquares(rows, 0)) &&
      math.abs(shifted.head - fit.head - 100) < 1e-6 &&
      shifted.tail.zip(fit.tail).forall((a, b) => math.abs(a - b) < 1e-6)
    })
  }

  test("least squares handles features that are never set, and an exact fit") {
    val unused = LearnedCalls.leastSquares(Seq(Vector(1.0, 0.0) -> 2.0, Vector(1.0, 0.0) -> 4.0), 1)
    unused(0) shouldBe 3.0 +- 1e-9
    unused(1) shouldBe 0.0
    val exact = LearnedCalls.leastSquares(
      Seq(
        Vector(0.0, 1.0, 1.0) -> 3.0,
        Vector(1.0, 0.0, 1.0) -> 4.0,
        Vector(1.0, 1.0, 0.0) -> 5.0
      ),
      0
    )
    exact.zip(Vector(3.0, 2.0, 1.0)).foreach((weight, expected) => weight shouldBe expected +- 1e-9)
  }

  test("least squares refuses features the data can't tell apart, unless there's a ridge") {
    val unset = Seq(Vector(1.0, 0.0) -> 2.0, Vector(1.0, 0.0) -> 4.0)
    val collinear = (1 to 20).map(i => Seq(0.1, 0.7, 1.3).map(x => Vector(1.0, x, i / 7.0 * x) -> x))
    (unset +: collinear).foreach { rows =>
      an[IllegalArgumentException] should be thrownBy LearnedCalls.leastSquares(rows, 0)
      LearnedCalls.leastSquares(rows, 1).forall(_.isFinite) shouldBe true
    }
  }

  test("fit recovers a bidder from its own predictions") {
    val rng = Random(1)
    val examples = SimulatedCalls.sampleDecisions(1500, StuckDealer, rng).map((decision, bid) =>
      Example(
        decision,
        decision.options.map(option => BidValue(option, fitted.predict(decision, option), 0, Map.empty)),
        bid
      )
    )
    val refitted = LearnedCalls.fit(examples, 1e-6)
    val errors =
      for
        example <- examples
        value <- example.values
      yield math.abs(refitted.predict(example.decision, value.bid) - value.mean)
    refitted.models.keySet shouldBe modelKeys.toSet
    errors.max should be < 0.01
  }

  private def valued(decisions: Seq[(Decision, Option[Call])], value: (Decision, Option[Call]) => Double) =
    decisions.map((decision, bid) =>
      Example(decision, decision.options.map(option => BidValue(option, value(decision, option), 0, Map.empty)), bid)
    )

  test("adjusting adds the change in value, whatever else moves the values of both datasets") {
    val decisions = SimulatedCalls.sampleDecisions(1500, StuckDealer, Random(2))
    val change = weightsOf(key => key.round + 0.1 * key.position + 0.01 * key.kind.ordinal)
    def unexplained(decision: Decision) = math.sin(decision.hand.bits)
    val before = valued(decisions, (decision, _) => unexplained(decision))
    val after = valued(decisions, (decision, bid) => unexplained(decision) + change.predict(decision, bid))
    val adjusted = LearnedCalls.adjust(fitted, before, after, 1)
    adjusted.models.keySet shouldBe modelKeys.toSet
    decisions.foreach((decision, _) =>
      decision.options.foreach(bid =>
        adjusted.predict(decision, bid) shouldBe
          fitted.predict(decision, bid) + change.predict(decision, bid) +- 1e-6
      )
    )
  }

  test("adjusting keeps the models of bids the datasets don't have") {
    val decisions = SimulatedCalls.sampleDecisions(20, StuckDealer, Random(2)).filter(_._1.round == 1)
    val examples = valued(decisions, (_, _) => 1)
    LearnedCalls.adjust(fitted, examples, examples, 1).models.filter(_._1.round == 2) shouldBe
      fitted.models.filter(_._1.round == 2)
  }

  test("adjusting refuses datasets of different decisions") {
    val examples = valued(SimulatedCalls.sampleDecisions(5, StuckDealer, Random(2)), (_, _) => 0)
    Seq(examples.reverse, examples.tail, examples.map(e => e.copy(values = e.values.reverse))).foreach(other =>
      an[IllegalArgumentException] should be thrownBy LearnedCalls.adjust(fitted, examples, other, 1)
    )
  }

  test("runAdjustedFit writes the weights adjusted on every decision, and compares bidders on held-out ones") {
    val files = Seq.fill(4)(java.io.File.createTempFile("adjusted", ".csv"))
    val Seq(weights, before, after, out) = files.map(_.getPath): @unchecked
    try
      val passer = weightsOf(key => if key.kind == Kind.Pass then 1 else 0)
      java.nio.file.Files.write(java.nio.file.Path.of(weights), passer.toCsv.asJava)
      runOracleData("20", "2", "1", before, weights)
      runOracleData("20", "2", "1", after, weights, "1")
      val report = java.io.ByteArrayOutputStream()
      Console.withOut(report)(runAdjustedFit(weights, before, after, out, "5"))
      val (from, to) = (LearnedCalls.read(before), LearnedCalls.read(after))
      LearnedCalls.readWeights(out) shouldBe LearnedCalls.adjust(passer, from, to, 5)

      val quarters = to.indices.grouped(to.size / 4).toSeq
      def regret(fitTo: Seq[Int] => LearnedBidder) =
        val bids = quarters.flatMap(quarter =>
          val bidder = fitTo(to.indices.diff(quarter))
          quarter.map(i => bidder.best(to(i).decision))
        )
        f"${SimulatedCalls.compare(to.map(_.values), bids)._2}%.4f"
      report.toString.linesIterator.drop(2).map(_.split('|')(3).trim).toSeq shouldBe Seq(
        regret(_ => passer),
        regret(train => LearnedCalls.adjust(passer, train.map(from), train.map(to), 5)),
        regret(train => LearnedCalls.fit(train.map(to), 5)),
      )
    finally files.foreach(_.delete())
  }

  test("parse reads back what runOracleData writes, simulated with either bidder and player") {
    val out = java.io.File.createTempFile("oracle", ".csv")
    val weights = java.io.File.createTempFile("weights", ".csv")
    try
      java.nio.file.Files.write(weights.toPath, fitted.toCsv.asJava)
      LearnedCalls.readWeights(weights.getPath) shouldBe fitted
      Seq(
        (Seq.empty, RuleBidder.tuned, PartnerHighLow),
        (Seq(weights.getPath), fitted, PartnerHighLow),
        (Seq("rule", "2"), RuleBidder.tuned, SimulatedPlayer(2)),
      ).foreach { (extra, bidder, player) =>
        runOracleData((Seq("8", "3", "3", out.getPath) ++ extra)*)
        val examples = LearnedCalls.read(out.getPath)
        val rng = Random(3)
        val decisions = SimulatedCalls.sampleDecisions(8, bidder, rng)
        examples.size shouldBe decisions.size
        examples.zip(decisions).foreach { case (example, (decision, bid)) =>
          val read = example.decision
          (read.round, read.position, read.hand, read.upCard) shouldBe
            (decision.round, decision.position, decision.hand, decision.upCard)
          example.values.map(_.bid) shouldBe decision.options
          example.bid shouldBe bid
          example.values.foreach(_.outcomes.values.sum shouldBe 1.0 +- 1e-3)
          val values = SimulatedCalls.evaluate(decision, 3, bidder, player, rng)
          example.values.zip(values).foreach((read, value) => read.mean shouldBe value.mean +- 1e-3)
        }
      }
    finally
      out.delete()
      weights.delete()
  }

  test("runOracleData leaves an existing dataset alone when it can't read the weights") {
    val out = java.io.File.createTempFile("oracle", ".csv")
    try
      java.nio.file.Files.writeString(out.toPath, "kept")
      a[java.nio.file.NoSuchFileException] should be thrownBy
        runOracleData("1", "1", "1", out.getPath, out.getPath + ".missing")
      java.nio.file.Files.readString(out.toPath) shouldBe "kept"
    finally out.delete()
  }

  test("parse refuses a dataset without the outcome columns") {
    val lines = Seq(
      "decision,round,position,hand,hand_bits,up_card,bid,mean,std_err,rule_bid",
      "0,1,1,9♥ T♦ J♥ Q♣ K♠,98882,A♠,pass,-1.3800,0.1410,true",
    )
    an[IllegalArgumentException] should be thrownBy LearnedCalls.parse(lines.iterator)
  }

  test("parse reads each value's mean and standard error") {
    val lines = Seq(
      "decision,round,position,hand,hand_bits,up_card,bid,mean,std_err,rule_bid,-4,-2,-1,1,2,4",
      "0,1,1,9♥ T♦ J♥ Q♣ K♠,98882,A♠,pass,-1.3800,0.1410,true,0.1,0.5,0.2,0.2,0,0",
      "0,1,1,9♥ T♦ J♥ Q♣ K♠,98882,A♠,♠ alone,-1.6200,0.0714,false,0,0.9,0,0.05,0,0.05",
    )
    LearnedCalls.parse(lines.iterator) shouldBe Seq(Example(
      Decision(Seat.Left, Seat.Down, cards("9♥ T♦ J♥ Q♣ K♠"), parse("A♠"), 1),
      Seq(
        BidValue(None, -1.38, 0.141, Map(-4 -> 0.1, -2 -> 0.5, -1 -> 0.2, 1 -> 0.2, 2 -> 0.0, 4 -> 0.0)),
        BidValue(
          Some(Call(Suit.Spades, alone = true)),
          -1.62,
          0.0714,
          Map(-4 -> 0.0, -2 -> 0.9, -1 -> 0.0, 1 -> 0.05, 2 -> 0.0, 4 -> 0.05)
        ),
      ),
      None,
    ))
  }

  private def printed(run: => Unit): String =
    val out = java.io.ByteArrayOutputStream()
    Console.withOut(out)(run)
    out.toString

  test("runWeightsMatch plays both weights files with the chosen card play") {
    val files = Seq.fill(2)(java.io.File.createTempFile("weights", ".csv"))
    val paths = files.map(_.getPath)
    val caller = weightsOf(key => if key.kind == Kind.Alone then 1 else 0)
    try
      Seq(fitted, caller).zip(files).foreach((bidder, file) =>
        java.nio.file.Files.write(file.toPath, bidder.toCsv.asJava)
      )
      val rates = Seq("0" -> PartnerHighLow, "1" -> SimulatedPlayer(1)).map { (samples, player) =>
        val rate = ScoreAwareCalls.winRate(fitted, caller, player, 8, 4)
        printed(runWeightsMatch(paths(0), paths(1), "8", "4", samples)) should include(f"${100 * rate}%.2f%% ")
        rate
      }
      rates.distinct.size shouldBe 2
    finally files.foreach(_.delete())
  }

  test("runAdjustedFit keeps the given models of bids a quarter's training data doesn't have") {
    val files = Seq.fill(4)(java.io.File.createTempFile("adjusted", ".csv"))
    val Seq(weights, before, after, out) = files.map(_.getPath): @unchecked
    try
      java.nio.file.Files.write(java.nio.file.Path.of(weights), fitted.toCsv.asJava)
      runOracleData("1", "2", "1", before, weights)
      runOracleData("1", "2", "1", after, weights, "1")
      printed(runAdjustedFit(weights, before, after, out)).linesIterator.size shouldBe 5
      LearnedCalls.readWeights(out) shouldBe
        LearnedCalls.adjust(fitted, LearnedCalls.read(before), LearnedCalls.read(after), 1)
    finally files.foreach(_.delete())
  }

  test("runBidderMatch averages every chunk of games with the chosen card play") {
    Seq("0" -> PartnerHighLow, "1" -> SimulatedPlayer(1)).foreach { (samples, player) =>
      val results = Seq(150L, 151L).map(LearnedCalls.headToHead(RuleBidder.tuned, StuckDealer, player, 1, _))
      val (points, wins) = (results.map(_._1).sum / 2, results.map(_._2).sum / 2)
      printed(runBidderMatch("2", samples, "3")).linesIterator.toSeq(2) shouldBe
        f"| RuleBidder.tuned | StuckDealer | 4 | $points%+.3f | ${100 * wins}%.1f%% |"
    }
  }

  test("runLearnedMatch plays the other bidders, and the oracle if asked, with the chosen card play") {
    val rows = Seq("0" -> PartnerHighLow, "rules" -> RulePlayer()).map { (play, player) =>
      val others = Seq(StuckDealer, RuleBidder.tuned, OracleBidder(100, player = player)).zip(Seq(3, 3, 1))
      val expected = others.map { (other, games) =>
        val (points, wins) = LearnedCalls.headToHead(fitted, other, player, games, 5)
        f"${2 * games} | $points%+.3f | ${100 * wins}%.1f%% |"
      }
      val printedRows = printed(runLearnedMatch("3", "1", "5", play)).linesIterator.slice(2, 5).toSeq
      printedRows.map(_.split(" \\| ", 2).last) shouldBe expected
      expected
    }
    rows.transpose.foreach(_.distinct should have size 2)
    printed(runLearnedMatch("1", "0", "5")) shouldBe printed(runLearnedMatch("1", "0", "5", "0"))
    printed(runLearnedMatch("1", "0", "5")) should not include "OracleBidder"
  }

  test("head to head is even against itself, and the two sides mirror each other") {
    check(
      forAll(arbitrary[Long]) { seed =>
        val (points, wins) = LearnedCalls.headToHead(fitted, fitted, PartnerHighLow, 5, seed)
        val (ahead, won) = LearnedCalls.headToHead(fitted, StuckDealer, PartnerHighLow, 5, seed)
        val (behind, lost) = LearnedCalls.headToHead(StuckDealer, fitted, PartnerHighLow, 5, seed)
        points == 0 && wins == 0.5 && math.abs(ahead + behind) < 1e-9 && math.abs(won + lost - 1) < 1e-9
      },
      minSuccessful(20)
    )
    val (points, wins) = LearnedCalls.headToHead(fitted, StuckDealer, PartnerHighLow, 100, 0)
    points should (be > 0.0 and be < 4.0)
    wins should be > 0.6
  }
