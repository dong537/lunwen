package cn.luwneshacha.thesis.rules;

/** Counts the candidate checks with complete and incomplete evidence. */
public record RuleCoverage(int candidateCount, int knownCount, int unknownCount) {
  public RuleCoverage {
    if (candidateCount < 0 || knownCount < 0 || unknownCount < 0
        || knownCount + unknownCount != candidateCount)
      throw new IllegalArgumentException("coverage counts must be non-negative and add up");
  }
}
