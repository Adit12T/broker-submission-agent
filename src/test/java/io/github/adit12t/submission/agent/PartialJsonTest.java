package io.github.adit12t.submission.agent;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PartialJsonTest {
    private final PartialJson<SubAgents.Found> json = new PartialJson<>(SubAgents.Found.class);

    @Test
    void keepsTheCompleteItemsOfACutAnswer() {
        var found = json.convert("{\"items\":[{\"field\":\"a\",\"value\":\"1\",\"quote\":\"x\"},{\"field\":\"b\",\"val");
        assertThat(found.items()).extracting(SubAgents.Item::field).containsExactly("a");
    }

    @Test
    void refusesTextThatIsNotJson() { assertThatThrownBy(() -> json.convert("Sorry, I cannot do this.")).isInstanceOf(RuntimeException.class); }
}
