package de.campusshop.dispatch.repository;

import de.campusshop.dispatch.config.DispatchProperties;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import software.amazon.awssdk.core.ResponseBytes;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.DeleteObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectResponse;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import software.amazon.awssdk.services.s3.model.S3Exception;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Repository test with a mocked S3Client */
@ExtendWith(MockitoExtension.class)
class S3ManifestArchiveTest {

    private static final String BUCKET = "test-bucket";
    private static final String KEY = "manifests/C-1/ref-1.json";

    @Mock
    private S3Client s3;

    private S3ManifestArchive archive;

    @BeforeEach
    void setUp() {
        DispatchProperties properties = new DispatchProperties(
                new DispatchProperties.Archive(BUCKET),
                new DispatchProperties.Shipments("table"),
                new DispatchProperties.Aws("http://localhost:4566", "eu-central-1", "test", "test"));
        archive = new S3ManifestArchive(s3, properties);
    }

    @Test
    void archiveUploadsTheExactBytesAsJsonToTheConfiguredBucket() throws IOException {
        byte[] raw = "{ \"carrierInternalNotes\" : \"keep\" }".getBytes(StandardCharsets.UTF_8);

        archive.archive(KEY, raw);

        ArgumentCaptor<PutObjectRequest> request = ArgumentCaptor.forClass(PutObjectRequest.class);
        ArgumentCaptor<RequestBody> body = ArgumentCaptor.forClass(RequestBody.class);
        verify(s3).putObject(request.capture(), body.capture());

        assertThat(request.getValue().bucket()).isEqualTo(BUCKET);
        assertThat(request.getValue().key()).isEqualTo(KEY);
        assertThat(request.getValue().contentType()).isEqualTo("application/json");
        assertThat(body.getValue().contentStreamProvider().newStream().readAllBytes()).isEqualTo(raw);
    }

    @Test
    void fetchReturnsTheStoredBytes() {
        byte[] raw = "{}".getBytes(StandardCharsets.UTF_8);
        when(s3.getObjectAsBytes(any(GetObjectRequest.class)))
                .thenReturn(ResponseBytes.fromByteArray(GetObjectResponse.builder().build(), raw));

        assertThat(archive.fetch(KEY)).hasValueSatisfying(bytes -> assertThat(bytes).isEqualTo(raw));

        ArgumentCaptor<GetObjectRequest> request = ArgumentCaptor.forClass(GetObjectRequest.class);
        verify(s3).getObjectAsBytes(request.capture());
        assertThat(request.getValue().bucket()).isEqualTo(BUCKET);
        assertThat(request.getValue().key()).isEqualTo(KEY);
    }

    @Test
    void fetchOfAMissingKeyIsEmpty() {
        when(s3.getObjectAsBytes(any(GetObjectRequest.class)))
                .thenThrow(NoSuchKeyException.builder().message("no such key").build());

        assertThat(archive.fetch(KEY)).isEmpty();
    }

    @Test
    void otherS3FailuresAreNotSwallowed() {
        when(s3.getObjectAsBytes(any(GetObjectRequest.class)))
                .thenThrow(S3Exception.builder().message("boom").statusCode(500).build());

        assertThatThrownBy(() -> archive.fetch(KEY)).isInstanceOf(S3Exception.class);
    }

    @Test
    void removeDeletesTheObject() {
        archive.remove(KEY);

        ArgumentCaptor<DeleteObjectRequest> request = ArgumentCaptor.forClass(DeleteObjectRequest.class);
        verify(s3).deleteObject(request.capture());
        assertThat(request.getValue().bucket()).isEqualTo(BUCKET);
        assertThat(request.getValue().key()).isEqualTo(KEY);
    }
}
