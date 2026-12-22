package com.joykit.modular.upload.repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Shared upload metadata. Mutations of a session are serialized by a PostgreSQL row lock. */
@Repository
@RequiredArgsConstructor
public class UploadStore {
    public record Session(UUID id, long ownerId, String name, long size, String fingerprint,
                          int chunkSize, int chunkCount, String status, Instant expiresAt, Instant updatedAt) {}
    public record Part(int index, int size, String sha256) {}
    public record CleanupJob(UUID id, String status, int attempts, UUID lease) {}
    public record CleanupFailure(UUID id, String name, int attempts, String error, Instant nextRetryAt, boolean canRetry) {}

    private final JdbcTemplate jdbc;

    public void lockOwner(long owner) {
        jdbc.queryForObject("SELECT 1 FROM (SELECT pg_advisory_xact_lock(?, ?)) AS locked",
                Integer.class, 73921, (int) (owner ^ (owner >>> 32)));
    }

    private static Session session(ResultSet rs) throws SQLException {
        return new Session(rs.getObject("id", UUID.class), rs.getLong("owner_id"), rs.getString("file_name"),
                rs.getLong("file_size"), rs.getString("fingerprint"), rs.getInt("chunk_size"),
                rs.getInt("chunk_count"), rs.getString("status"), rs.getTimestamp("expires_at").toInstant(),
                rs.getTimestamp("updated_at").toInstant());
    }

    public Optional<Session> find(UUID id, long owner, boolean lock) {
        return jdbc.query("SELECT * FROM public.upload_session WHERE id = ? AND owner_id = ?" + (lock ? " FOR UPDATE" : ""),
                (rs, row) -> session(rs), id, owner).stream().findFirst();
    }

    public Optional<Session> active(long owner, String fingerprint, long size) {
        return jdbc.query("""
                SELECT * FROM public.upload_session
                WHERE owner_id = ? AND fingerprint = ? AND file_size = ? AND status = 'UPLOADING' AND expires_at > now()
                """, (rs, row) -> session(rs), owner, fingerprint, size).stream().findFirst();
    }

    public List<Session> list(long owner, int offset, int limit) {
        return jdbc.query("""
                SELECT * FROM public.upload_session WHERE owner_id = ?
                  AND (status = 'COMPLETED' OR (status = 'UPLOADING' AND expires_at > now()))
                ORDER BY updated_at DESC, id LIMIT ? OFFSET ?
                """, (rs, row) -> session(rs), owner, limit, offset);
    }

    public void insert(UUID id, long owner, String name, long size, String fingerprint,
                       int chunkSize, int count, long ttlSeconds) {
        jdbc.update("""
                INSERT INTO public.upload_session
                  (id, owner_id, file_name, file_size, fingerprint, chunk_size, chunk_count, status, expires_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, 'UPLOADING', now() + (? * interval '1 second'))
                """, id, owner, name, size, fingerprint, chunkSize, count, ttlSeconds);
    }

    public List<Part> parts(UUID id) {
        return jdbc.query("SELECT part_index, size_bytes, sha256 FROM public.upload_part WHERE upload_id = ? ORDER BY part_index",
                (rs, row) -> new Part(rs.getInt(1), rs.getInt(2), rs.getString(3)), id);
    }

    public Optional<Part> part(UUID id, int index) {
        return jdbc.query("SELECT part_index, size_bytes, sha256 FROM public.upload_part WHERE upload_id = ? AND part_index = ?",
                (rs, row) -> new Part(rs.getInt(1), rs.getInt(2), rs.getString(3)), id, index).stream().findFirst();
    }

    public void savePart(UUID id, int index, int size, String hash, long ttlSeconds) {
        jdbc.update("""
                INSERT INTO public.upload_part (upload_id, part_index, size_bytes, sha256) VALUES (?, ?, ?, ?)
                ON CONFLICT (upload_id, part_index) DO UPDATE SET size_bytes = excluded.size_bytes, sha256 = excluded.sha256
                """, id, index, size, hash);
        jdbc.update("""
                UPDATE public.upload_session SET updated_at = now(), expires_at = now() + (? * interval '1 second')
                WHERE id = ?
                """, ttlSeconds, id);
    }

    public void finish(UUID id, String status) {
        jdbc.update("""
                UPDATE public.upload_session SET status = ?, updated_at = now(), cleaned_at = NULL,
                  cleanup_attempts = 0, cleanup_next_at = NULL, cleanup_lease = NULL, cleanup_error = NULL
                WHERE id = ?
                """, status, id);
    }

    public void removeParts(UUID id) {
        jdbc.update("DELETE FROM public.upload_part WHERE upload_id = ?", id);
    }

    public void expire() {
        jdbc.update("""
                UPDATE public.upload_session SET status = 'EXPIRED', updated_at = now(), cleaned_at = NULL
                WHERE status = 'UPLOADING' AND expires_at <= now()
                """);
    }

    public void expireOwner(long owner) {
        jdbc.update("""
                UPDATE public.upload_session SET status = 'EXPIRED', updated_at = now(), cleaned_at = NULL
                WHERE owner_id = ? AND status = 'UPLOADING' AND expires_at <= now()
                """, owner);
    }

    public long activeCount(long owner) {
        Long count = jdbc.queryForObject("""
                SELECT count(*) FROM public.upload_session WHERE owner_id = ? AND status = 'UPLOADING'
                """, Long.class, owner);
        return count == null ? 0 : count;
    }

    public long reservedBytes(long owner) {
        Long bytes = jdbc.queryForObject("""
                SELECT COALESCE(sum(file_size), 0)::bigint FROM public.upload_session
                WHERE owner_id = ? AND status IN ('UPLOADING', 'COMPLETED')
                """, Long.class, owner);
        return bytes == null ? 0 : bytes;
    }

    public void releaseExpiredCleanupLeases() {
        jdbc.update("""
                UPDATE public.upload_session SET cleanup_lease = NULL,
                  cleanup_error = '清理任务中断，请检查服务日志',
                  cleanup_next_at = CASE WHEN cleanup_attempts >= 3 THEN NULL ELSE now() + interval '1 minute' END
                WHERE cleaned_at IS NULL AND cleanup_lease IS NOT NULL AND cleanup_next_at <= now()
                """);
    }

    public Optional<CleanupJob> claimCleanup(UUID lease) {
        return jdbc.query("""
                WITH candidate AS (
                  SELECT id FROM public.upload_session
                  WHERE status <> 'UPLOADING' AND cleaned_at IS NULL AND cleanup_attempts < 3
                    AND cleanup_lease IS NULL AND (cleanup_next_at IS NULL OR cleanup_next_at <= now())
                  ORDER BY updated_at LIMIT 1 FOR UPDATE SKIP LOCKED
                )
                UPDATE public.upload_session s SET cleanup_attempts = s.cleanup_attempts + 1,
                  cleanup_lease = ?, cleanup_next_at = now() + interval '1 hour'
                FROM candidate WHERE s.id = candidate.id
                RETURNING s.id, s.status, s.cleanup_attempts, s.cleanup_lease
                """, (rs, row) -> new CleanupJob(rs.getObject("id", UUID.class), rs.getString("status"),
                rs.getInt("cleanup_attempts"), rs.getObject("cleanup_lease", UUID.class)), lease).stream().findFirst();
    }

    public boolean markClean(CleanupJob job) {
        return jdbc.update("""
                UPDATE public.upload_session SET cleaned_at = now(), cleanup_next_at = NULL,
                  cleanup_lease = NULL, cleanup_error = NULL
                WHERE id = ? AND status = ? AND cleanup_lease = ?
                """, job.id(), job.status(), job.lease()) == 1;
    }

    public void cleanupFailed(CleanupJob job, String error) {
        jdbc.update("""
                UPDATE public.upload_session SET cleanup_error = ?, cleanup_lease = NULL,
                  cleanup_next_at = CASE WHEN cleanup_attempts >= 3 THEN NULL
                    WHEN cleanup_attempts = 1 THEN now() + interval '1 minute'
                    ELSE now() + interval '5 minutes' END
                WHERE id = ? AND status = ? AND cleanup_lease = ?
                """, error, job.id(), job.status(), job.lease());
    }

    public List<CleanupFailure> cleanupFailures(long owner) {
        return jdbc.query("""
                SELECT id, file_name, cleanup_attempts, cleanup_error, cleanup_next_at,
                  (cleanup_attempts >= 3 AND cleanup_lease IS NULL) AS can_retry
                FROM public.upload_session
                WHERE owner_id = ? AND cleaned_at IS NULL AND cleanup_error IS NOT NULL
                ORDER BY updated_at DESC LIMIT 50
                """, (rs, row) -> new CleanupFailure(rs.getObject("id", UUID.class), rs.getString("file_name"),
                rs.getInt("cleanup_attempts"), rs.getString("cleanup_error"),
                rs.getTimestamp("cleanup_next_at") == null ? null : rs.getTimestamp("cleanup_next_at").toInstant(),
                rs.getBoolean("can_retry")), owner);
    }

    public boolean retryCleanup(long owner, UUID id) {
        return jdbc.update("""
                UPDATE public.upload_session SET cleanup_attempts = 0, cleanup_next_at = NULL, cleanup_error = NULL
                WHERE id = ? AND owner_id = ? AND status <> 'UPLOADING' AND cleaned_at IS NULL
                  AND cleanup_attempts >= 3 AND cleanup_lease IS NULL
                """, id, owner) == 1;
    }
}
