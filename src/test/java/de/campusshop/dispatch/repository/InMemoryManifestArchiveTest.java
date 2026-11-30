package de.campusshop.dispatch.repository;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

class InMemoryManifestArchiveTest {

    private final InMemoryManifestArchive archive = new InMemoryManifestArchive();
    private static final String KEY = "manifests/C-1/ref-1.json";

    @Test
    void archivedBytesComeBackUnchanged() {
        byte[] raw = "{ \"odd\" :  \"spacing\", \"carrierInternalNotes\": 1 }".getBytes(StandardCharsets.UTF_8);
        archive.archive(KEY, raw);

        assertThat(archive.fetch(KEY)).hasValueSatisfying(bytes -> assertThat(bytes).isEqualTo(raw));
    }

    @Test
    void storedBytesAreCopiedSoLaterChangesDoNotLeakIn() {
        byte[] raw = "abc".getBytes(StandardCharsets.UTF_8);
        archive.archive(KEY, raw);
        raw[0] = 'X';

        assertThat(archive.fetch(KEY).orElseThrow()).isEqualTo("abc".getBytes(StandardCharsets.UTF_8));
    }

    @Test
    void fetchedBytesAreCopiesToo() {
        archive.archive(KEY, "abc".getBytes(StandardCharsets.UTF_8));
        archive.fetch(KEY).orElseThrow()[0] = 'X';

        assertThat(archive.fetch(KEY).orElseThrow()).isEqualTo("abc".getBytes(StandardCharsets.UTF_8));
    }

    @Test
    void fetchOfMissingKeyIsEmpty() {
        assertThat(archive.fetch("manifests/none.json")).isEmpty();
    }

    @Test
    void removeDeletesTheObject() {
        archive.archive(KEY, "abc".getBytes(StandardCharsets.UTF_8));
        archive.remove(KEY);

        assertThat(archive.fetch(KEY)).isEmpty();
    }

    @Test
    void removingAMissingKeyIsNotAnError() {
        assertThatCode(() -> archive.remove("manifests/none.json")).doesNotThrowAnyException();
    }
}
