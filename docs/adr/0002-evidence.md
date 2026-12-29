# ADR 2: No value without a quote

**Status:** accepted

**Context.** A wrong value in an underwriter's file is worse than a missing value, because nobody looks for it.

**Decision.** A model must return the words that show each value. Code checks that the words are in the document and that the value is in the words. A short quote, such as `49`, must point to exactly one line. If a check fails, the value is not used and the file lists it as refused.

**Result.** The review desk can show the proof for each value. The check cannot detect a real quote that the model assigned to the wrong field. The person sees the quote and can correct this.
