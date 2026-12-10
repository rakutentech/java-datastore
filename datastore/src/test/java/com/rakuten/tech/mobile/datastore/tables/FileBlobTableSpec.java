/*
 * Copyright 2017 Rakuten, Inc.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.rakuten.tech.mobile.datastore.tables;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.rakuten.tech.mobile.datastore.keys.CodedKey;
import com.rakuten.tech.mobile.datastore.keys.Utf8KeyCoder;
import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.apache.commons.io.FileUtils;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

@DisplayName("Using FileBlobTable")
class FileBlobTableSpec extends BlobTableSpecBase {

  private static final String TABLE_NAME = "default";
  private static final CodedKey KEY = new Utf8KeyCoder().encode("foo");

  private File temporaryFolder;
  private FileBlobTable fileTable;

  @BeforeEach
  void beforeEach() throws IOException {
    final String name = "tests-" + UUID.randomUUID() + "-" + Timestamp.valueOf(LocalDateTime.now());
    temporaryFolder = new File(FileUtils.getTempDirectory(), name);
    FileUtils.deleteDirectory(temporaryFolder);
    fileTable = new FileBlobTable(TABLE_NAME, temporaryFolder);
    setTable(fileTable);
  }

  @AfterEach
  void afterEach() throws IOException {
    setTable(null);
    fileTable = null;
    FileUtils.deleteDirectory(temporaryFolder);
  }

  @Nested
  @DisplayName("When a file is too large to fit in a buffer")
  class TooLarge {

    @BeforeEach
    void beforeEach() throws IOException {
      fileTable.put(KEY, ByteBuffer.wrap(new byte[]{1, 2, 3}));

      final File[] files = new File(temporaryFolder, TABLE_NAME).listFiles();
      assertThat(files).hasSize(1);
      try (RandomAccessFile file = new RandomAccessFile(files[0], "rw")) {
        file.setLength(Integer.MAX_VALUE + 1L);
      }
    }

    @Test
    @DisplayName("Requesting the value throws")
    void get() {
      assertThatThrownBy(() -> fileTable.get(KEY)).isInstanceOf(IOException.class);
    }
  }

  @Nested
  @DisplayName("When a value is overwritten")
  class Overwriting {

    private static final int BLOB_SIZE = 1 << 20;
    private static final int WRITERS = 8;

    @Test
    @DisplayName("The new value replaces the old one")
    void replace() throws IOException {
      fileTable.put(KEY, ByteBuffer.wrap(new byte[]{1, 2, 3}));
      fileTable.put(KEY, ByteBuffer.wrap(new byte[]{4, 5}));

      assertThat(fileTable.get(KEY)).isEqualTo(ByteBuffer.wrap(new byte[]{4, 5}));
    }

    @Test
    @DisplayName("No temporary file is left behind")
    void noLeftover() throws IOException {
      fileTable.put(KEY, ByteBuffer.wrap(new byte[]{1, 2, 3}));
      fileTable.put(KEY, ByteBuffer.wrap(new byte[]{4, 5}));

      assertThat(new File(temporaryFolder, TABLE_NAME).list()).hasSize(1);
    }

    @Test
    @DisplayName("Concurrent writers leave one complete value")
    void concurrentWriters() throws Exception {
      final ExecutorService executor = Executors.newFixedThreadPool(WRITERS);
      try {
        final List<Callable<Void>> writers = new ArrayList<>();
        for (int i = 0; i < WRITERS; i++) {
          final byte[] blob = new byte[BLOB_SIZE];
          Arrays.fill(blob, (byte) (i + 1));
          writers.add(() -> {
            fileTable.put(KEY, ByteBuffer.wrap(blob));
            return null;
          });
        }
        for (Future<Void> result : executor.invokeAll(writers)) {
          result.get();
        }
      } finally {
        executor.shutdownNow();
      }

      final ByteBuffer value = fileTable.get(KEY);
      assertThat(value).isNotNull();
      assertThat(value.remaining()).isEqualTo(BLOB_SIZE);
      assertThat(value.array()).containsOnly(value.get(0));
      assertThat(new File(temporaryFolder, TABLE_NAME).list()).hasSize(1);
    }
  }
}
