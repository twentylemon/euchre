# euchre

Euchre strategy simulations in Scala 3 (sbt 2). The 2015 paper is in `paper/` and its original C++ in `euchre/`. The C++ is kept for reference only and isn't built. The current effort is trump calling, tracked in #8. Each work item there has its own issue.

## Layout

- `src/main/scala/org/lemon/euchre/` holds the model:
  - `Card`, and `Cards`, an opaque 24-bit set
  - `Suit`/`Rank`, `Seat`/`Team`, `Trick`
  - `Ranking`, the card scores and the trick-win tables
  - `Knowledge`, what a seat can infer from public play
  - `Strategy`, which is a `Bidder` and a `Player`. `StuckDealer` is the paper's bidding. `Composite` pairs any bidder with any trick player.
  - `Game`, the engine, which validates every call and play
  - `Tournament`, the paper's matchups
  - `CallingTournament`, the paper's strategies against each other with both teams bidding alike, for each of its `bidders`
  - `SampledDeal`, one random way the cards a seat can't see could lie, and whether it fits the bidding
  - `CardPlay`, which compares two trick players on the same deals and the same bidding
  - `PerfectPlay`, which solves a hand with every card visible, `Mistakes`, which counts the points a player gives up against that, and `PerfectBids`, which finds the best bid with every card visible. A `SightedPlayer` is shown every hand, but only at the seats `Game` is told are `sighted`, so an ordinary `Player` can't look.
  - `PlayRules`, which plays `RulePlayer` against the other players and itself without each rule
  - `BiddingStats`, which reports on how calls turn out and replays stuck deals with each legal suit
  - `RuleSweep`, self-play tuning of `RuleBidder`'s thresholds, and matches for `RuleBidder.improved` with each change left out
  - `SimulatedCalls`, which values each bid open at a `Decision` by playing it out on sampled deals consistent with the earlier passes
  - `LearnedCalls`, which reads `SimulatedCalls`' dataset, fits `LearnedBidder` to it, and plays bidders head to head
  - `WinChance`, each team's chance of winning the game from any `Score`. `WinChance.selfPlay` holds the hand outcomes it's built from.
  - `ScoreAwareCalls`, which fits `ScoreAwareBidder` to the same dataset and compares it with the bidders that ignore the score
- `strategies/` holds the paper's agents, plus `RuleBidder` (rule-based bidding on `HandStrength`), `OracleBidder` (the best simulated bid, slow) and `LearnedBidder` (linear models of the simulated points on `BidFeatures`). `LearnedBidder.fitted` reads its weights from `src/main/resources/learned-bidder.csv`. `ScoreAwareBidder` predicts the chance of each outcome instead and bids for the best `WinChance`, with its weights in `score-aware-bidder.csv`. Refit both whenever `BidFeatures` or `RuleBidder.tuned` changes. `RuleBidder.improved` is the better rule for people, and `tuned` stays as the bidder the datasets were simulated with. `SimulatedPlayer` plays tricks by simulating the rest of the hand, optionally only on deals that fit the bidding. `RulePlayer` is the card play for people, a few rules that come within 0.02 points a hand of `SimulatedPlayer(50)`. `Strategies.all` lists the paper's agents. Bidding is mixed in (`extends Strategy, StuckDealer`) and trick play composes other strategies (`PartnerHighLow.play(view)`), not inheritance.
- Tests in `src/test/scala/...` extend `UnitTest` (`AnyFunSuite` with `Matchers` and `Checkers`, 1000 successful property cases). `Generators` has the `Arbitrary` instances, `parse("A♥")`, and `spyHand`, which plays a hand with random bidding and records every `PlayView`.

## Commands

- Test: `sbt test`. sbt 2's `test` is incremental, and `testFull` forces a full run. One class: `sbt "testOnly org.lemon.euchre.GameTest"`.
- `sbt a b` only runs `a`, so write `sbt "a; b"`.
- Format: `sbt "scalafmtAll; scalafmtSbt"`. CI runs `scalafmtCheckAll; scalafmtSbtCheck`.
- Tournament: `sbt "runMain org.lemon.euchre.runTournament 10001 1 5"`. MonteCarlo takes about 30 s a game.
- Tournament with real bidding: `runCallingTournament 5000 1 all` takes about 35 minutes. The last two arguments pick one bidder (`stuck`, `rule` or `aware`) and a comma-separated list of players.
- Simulated card play: `runCardPlay 6000 50 1 rule 1500` compares `SimulatedPlayer` with the paper's best players, by points per hand and in full games. It takes over half an hour, and hours with `aware`, which is slow to replay.
- Bidding report: `sbt "runMain org.lemon.euchre.runBiddingStats 10000 1 PartnerHighLow rule"` (the last argument is `stuck` or `rule`). Rule bidding against the stuck dealer: `runRuleCallers 10000 1`.
- Simulated calls: `runSimulatedCalls 500 2000 1` reports on sample counts and on the rule bidder against the oracle. `runOracleData 5000 200 1 oracle.csv` writes the dataset, and `runOracleMatch 1000 100 1` plays the oracle against the rule bidder. All three take tens of minutes.
- Learned caller: `runOracleData 8000 50 2 train.csv rule rules` writes the training set and `runOracleData 5000 50 1 test.csv rule rules` the held-out one, with `RulePlayer` at every seat. `runLearnedFit train.csv test.csv src/main/resources/learned-bidder.csv` fits the weights in under a minute. `runLearnedMatch 10000 1000 1 rules` plays the result against the other bidders. With a weights file as a fifth argument, `runOracleData` has every seat bid like that `LearnedBidder` instead of `RuleBidder.tuned`. `runWeightsMatch a.csv b.csv 50000 1` plays two weights files against each other.
- Calls with better card play: `runOracleData 500 50 1 sim.csv rule 20` has every seat play tricks like `SimulatedPlayer(20)`, and takes about 30 minutes. The same command with `rules` writes the same decisions with `RulePlayer`, and `runAdjustedFit src/main/resources/learned-bidder.csv rules.csv sim.csv out.csv` moves the weights by the difference. `runBidderMatch 3000 20 1` plays the bidders with that card play, as does `runWeightsMatch` with `20` as a fifth argument.
- Card-play rules: `runPlayRules 50000 10000 1 50 10000` plays `RulePlayer` against the other players, itself without each rule, and `SimulatedPlayer(50)`.
- Perfect information: `runPerfectPlay 5000 1000 1 50` compares the trick players with players who see every card, and `runPerfectBids 10000 1 0 rules` does the same for the bidders. A third argument of `100` adds `OracleBidder(100)`, which is slow, so use about 1500 deals.
- Score-aware caller: `runWinChance 100000 1 rules` measures the outcomes for `WinChance.selfPlay` (5 minutes). Remeasure them when `LearnedBidder.fitted` changes. `runScoreAwareFit train.csv test.csv src/main/resources/score-aware-bidder.csv` fits the weights to the learned caller's datasets, and `runScoreAwareMatch 50000 1000 1 rules` plays the result.
- Card play in bidding commands: `runOracleData`, `runWeightsMatch`, `runBidderMatch`, `runRuleMatch`, `runLearnedMatch`, `runScoreAwareMatch`, `runPerfectBids` and `runWinChance` take `rules` for `RulePlayer`, `0` for PartnerHighLow, or a number of samples for `SimulatedPlayer`.
- Improved rule: `runRuleMatch 100000 1 rules` plays `RuleBidder.improved` against the other bidders and against itself without each change. A fourth argument like `1,4` picks matches, and `20` as the third plays with `SimulatedPlayer(20)`.
- Sweep: `runRuleSweep 4000 2 1 0.01` takes over an hour. Run long jobs outside sbt, with `sbt package` and then `java -cp <the coursier jars>:<the package jar> org.lemon.euchre.runRuleSweep ...`, so the sbt server stays free.
- A running `runMain` holds the sbt server, so other sbt commands queue behind it.
- Keep long-running output out of `/tmp`, which gets purged.

## Workflow

- One PR per work item, each on its own `twentylemon/<slug>` branch off the current `main`. Keep the tracking issue's work items, decisions and status current.
- Commit messages use gitmoji and a lowercase imperative summary, with identifiers in backticks: ``:sparkles: add `RuleBidder` ``. In use: `:sparkles:`, `:bug:`, `:zap:`, `:recycle:`, `:art:`, `:white_check_mark:`.
- Explanations go in commit messages and PR bodies, not in the source.
- Games are seeded. Any randomness a strategy needs comes from `view.rng`, so runs are reproducible.

## Code review

- Review every work item automatically, without being asked. Do it once the full suite passes and every mutant is caught, and before opening the PR: commit, then run the `code-review` skill at `high` on the branch's diff against `main`.
- Run the review in a forked background agent, one per review. This is standing permission to start it without asking. If the skill doesn't fork by itself, start a fork with the Agent tool and have it run the skill. The fork only reports findings, and the main session makes the fixes.
- While it runs, leave the code under review alone. Work on the PR body or wait for long jobs instead.
- Check each finding against the code before acting on it. Reproduce a real bug as a failing test, then fix it. If a finding is wrong or not worth fixing, leave the code alone and tell the user why.
- After the fixes, rerun the full suite and the format check, and mutation-check the changed code. If a fix changes how a strategy bids or plays, rerun the results the PR reports.
- Review again only if the fixes were substantial, and then only the fixes.
- Later changes to an open PR get the same review before they're pushed, unless they only touch docs or tests.
- Tell the user what the review found and what was done about it. Leave the review out of commits and PR bodies, except where a fix needs explaining.

## Code style

- No comments that restate the code. Use clear names instead. Scaladoc describes a strategy's rule, or anything the signature doesn't say.
- Keep descriptive names even where `-Wunused` flags them.
- scalafmt, `maxColumn = 120`.

## Tests

- Properties state real properties (legality, soundness, invariants). They don't re-implement the function.
- Use the most generic generator that fits. Avoid `==>` and `suchThat`, and generate the shape you need instead (`trickAndRest`).
- Rule details (scoring, the left bower) also get example tests.
- Mutation-check every change. Inject several targeted mutants into each changed source file (off-by-one, a flipped condition, a dropped branch, a wrong constant), run the tests, and restore the code. Every mutant must fail a test, unless it's equivalent. Add tests for any that survive. The mutants are a testing tool only, so leave them out of commits and PR bodies. Full stryker isn't needed.
- Bug fixes: write the tests first. They must fail on the unfixed code.
