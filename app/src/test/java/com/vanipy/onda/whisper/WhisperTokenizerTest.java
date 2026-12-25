package com.vanipy.onda.whisper;

import static org.junit.Assert.*;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.List;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

/** The tokenizer's decode path: real pieces, a special token, and an id it has never seen. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class WhisperTokenizerTest {

    private static WhisperTokenizer tokenizer() throws Exception {
        String json = "{\"model\":{\"vocab\":{\"he\":1,\"llo\":2,\"\u0120world\":3}},"
                + "\"added_tokens\":["
                + "{\"id\":10,\"content\":\"<|startoftranscript|>\",\"special\":true},"
                + "{\"id\":11,\"content\":\"<|notspecial|>\",\"special\":false}]}";
        File f = File.createTempFile("tokenizer", ".json");
        f.deleteOnExit();
        Files.write(f.toPath(), json.getBytes(StandardCharsets.UTF_8));
        return new WhisperTokenizer(f.getAbsolutePath());
    }

    @Test public void piecesJoinIntoTextAndSpecialTokensAreDropped() throws Exception {
        WhisperTokenizer t = tokenizer();
        assertEquals("hello world", t.decode(Arrays.asList(1, 2, 3)));
        assertEquals("hello world", t.decode(Arrays.asList(10, 1, 2, 3)));
    }

    @Test public void anUnknownIdIsSkippedRatherThanGuessed() throws Exception {
        WhisperTokenizer t = tokenizer();
        assertEquals("he", t.decode(Arrays.asList(1, 999)));
    }

    @Test public void aCharacterOutsideTheByteTableWritesNothing() throws Exception {
        // GPT-2's byte table maps every byte to a printable character; a piece holding a
        // character that is not in that table has no byte to write, and the decoder skips it
        // rather than writing a guess.
        String json = "{\"model\":{\"vocab\":{\"a\\u4e00b\":1}},\"added_tokens\":[]}";
        File f = File.createTempFile("tokenizer-unmapped", ".json");
        f.deleteOnExit();
        Files.write(f.toPath(), json.getBytes(StandardCharsets.UTF_8));
        WhisperTokenizer t = new WhisperTokenizer(f.getAbsolutePath());
        assertEquals("ab", t.decode(Arrays.asList(1)));
    }

    @Test public void aSpecialIdIsFoundByNameWithAFallbackWhenItIsNotThere() throws Exception {
        WhisperTokenizer t = tokenizer();
        assertEquals(10, t.specialId("<|startoftranscript|>", 7));
        assertEquals(7, t.specialId("<|notthere|>", 7));
        List<Integer> ids = Arrays.asList(11);
        assertEquals("<|notspecial|>", t.decode(ids));
    }
}
