package com.englesoft.netspeedindicator.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.englesoft.netspeedindicator.data.local.entity.UsageEntity
import kotlinx.coroutines.flow.Flow

/**
 * Data Access Object for usage data
 * Provides type-safe database operations
 */
@Dao
interface UsageDao {
    /**
     * Insert or update usage data
     * If date already exists, replace with new values
     */
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertOrUpdate(usage: UsageEntity)
    
    /**
     * Get usage for a specific date
     */
    @Query("SELECT * FROM usage WHERE date = :date")
    suspend fun getByDate(date: String): UsageEntity?
    
    /**
     * Get usage for a date range (inclusive)
     */
    @Query("SELECT * FROM usage WHERE date BETWEEN :startDate AND :endDate ORDER BY date DESC")
    suspend fun getByDateRange(startDate: String, endDate: String): List<UsageEntity>
    
    /**
     * Observe usage for a specific date
     */
    @Query("SELECT * FROM usage WHERE date = :date")
    fun observeByDate(date: String): Flow<UsageEntity?>
    
    /**
     * Get all usage records for a specific month
     * @param yearMonth Format: yyyy-MM (e.g., "2024-01")
     */
    // IMP-011: PK range scan (>= start AND < next month) instead of
    // a LIKE prefix scan that cannot use the primary-key index.
    @Query("SELECT * FROM usage WHERE date >= :startDate AND date < :endDateExclusive ORDER BY date DESC")
    suspend fun getByMonth(startDate: String, endDateExclusive: String): List<UsageEntity>

    /** Batch insert-or-replace in a single transaction (IMP-011). */
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(usages: List<UsageEntity>)
    
}
