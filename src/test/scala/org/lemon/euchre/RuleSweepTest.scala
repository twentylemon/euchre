package org.lemon.euchre

import org.lemon.euchre.Generators.given
import org.lemon.euchre.strategies.*
import org.scalacheck.*
import org.scalacheck.Arbitrary.*
import org.scalacheck.Prop.*

class RuleSweepTest extends UnitTest:

  private val start = RuleSweep.initial
  private val values = Gen.oneOf(RuleSweep.params).flatMap(param => Gen.oneOf(param.grid).map(param -> _))

  test("a bidder wins exactly half its games against itself") {
    check(
      forAll(arbitrary[Long])(seed => RuleSweep.winRate(start, start, PartnerHighLow, 10, seed) == 0.5),
      minSuccessful(20)
    )
  }

  test("win rates are complementary") {
    check(
      forAll(arbitrary[Long]) { seed =>
        RuleSweep.winRate(start, StuckDealer, Low, 10, seed) + RuleSweep.winRate(StuckDealer, start, Low, 10, seed) == 1
      },
      minSuccessful(20)
    )
  }

  test("each parameter sets exactly its own value") {
    check(forAll(values) { case (param, value) =>
      val moved = param.set(start, value)
      param.get(moved) == value && RuleSweep.params.filter(_ != param).forall(other =>
        other.get(moved) == other.get(start)
      )
    })
  }

  test("the sweep moves to a value only when it beats the current bidder by the margin") {
    check(
      forAll(values, arbitrary[Long], Gen.oneOf(0.0, 0.05)) { case ((param, value), seed, margin) =>
        val rate = RuleSweep.winRate(param.set(start, value), start, PartnerHighLow, 20, seed + 1)
        val grid = Seq(param.copy(grid = Seq(value)))
        val swept = RuleSweep.sweep(start, PartnerHighLow, 20, 1, seed, margin, grid)(_ => ())
        swept == (if rate > 0.5 + margin then param.set(start, value) else start)
      },
      minSuccessful(30)
    )
  }

  test("reverting every change to the improved rule gives back the tuned one") {
    val improved = RuleBidder.improved
    RuleSweep.reverted.map(_._2).distinct.size shouldBe 4
    RuleSweep.reverted.foreach((_, bidder) => bidder should not be improved)
    val fields = improved.productIterator.toSeq.indices
    fields.map(i =>
      (improved +: RuleSweep.reverted.map(_._2)).map(_.productElement(i)).find(_ != improved.productElement(i))
        .getOrElse(improved.productElement(i))
    ) shouldBe RuleBidder.tuned.productIterator.toSeq
  }

  test("runRuleMatch plays the chosen matches with the chosen card play") {
    val others = Seq("1" -> StuckDealer, "3" -> LearnedBidder.fitted, "6" -> RuleSweep.reverted(1)._2)
    val reports = Seq("0" -> PartnerHighLow, "1" -> SimulatedPlayer(1)).map { (samples, player) =>
      val out = java.io.ByteArrayOutputStream()
      Console.withOut(out)(runRuleMatch("6", "3", samples, others.map(_._1).mkString(",")))
      val rates = out.toString.linesIterator.drop(2).map(_.split('|')(2).trim).toSeq
      rates shouldBe others.map((_, other) =>
        f"${100 * ScoreAwareCalls.winRate(RuleBidder.improved, other, player, 6, 3)}%.2f%%"
      )
      rates
    }
    reports.distinct.size shouldBe 2
  }

  test("runRuleMatch plays every match when asked for all of them, or for none in particular") {
    val reports = Seq(Seq.empty, Seq("all")).map { rows =>
      val out = java.io.ByteArrayOutputStream()
      Console.withOut(out)(runRuleMatch((Seq("1", "3", "0") ++ rows)*))
      out.toString.linesIterator.toSeq
    }
    reports.head.size shouldBe 2 + 4 + RuleSweep.reverted.size
    reports.last shouldBe reports.head
  }
