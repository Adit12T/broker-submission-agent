package io.github.adit12t.submission.agent;

import org.springframework.ai.converter.BeanOutputConverter;

/**
 * Reads an answer that stops in the middle, as happens when a model reaches its output limit. The complete items are
 * kept and the last, broken one is dropped. This is safe, because code checks each value against the document later.
 */
class PartialJson<T> extends BeanOutputConverter<T> {
    PartialJson(Class<T> type) { super(type); }

    @Override
    public T convert(String text) {
        try {
            return super.convert(text);
        } catch (RuntimeException e) {
            int array = text.indexOf('['), end = text.lastIndexOf('}');
            if (array < 0 || end < array || text.indexOf('{') > array) throw e;
            return super.convert(text.substring(0, end + 1) + "]}");
        }
    }
}
