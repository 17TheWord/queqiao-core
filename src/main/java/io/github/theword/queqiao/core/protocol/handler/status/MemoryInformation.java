package io.github.theword.queqiao.core.protocol.handler.status;

import com.google.gson.annotations.SerializedName;

/**
 * 内存信息模型（{@code get_status} 响应中的 {@code memory_information}）
 *
 * <p>物理内存与 JVM 内存的字段形状不同：物理内存没有 {@code max}，JVM 内存有。
 * 因此两者使用独立类型，避免在物理内存里多序列化一个 {@code max} 改变协议形状。
 */
public final class MemoryInformation {

    @SerializedName("physical_memory")
    private final PhysicalMemory physicalMemory;

    @SerializedName("jvm_memory")
    private final JvmMemory jvmMemory;

    public MemoryInformation(PhysicalMemory physicalMemory, JvmMemory jvmMemory) {
        this.physicalMemory = physicalMemory;
        this.jvmMemory = jvmMemory;
    }

    public PhysicalMemory getPhysicalMemory() {
        return physicalMemory;
    }

    public JvmMemory getJvmMemory() {
        return jvmMemory;
    }

    /**
     * 物理内存信息
     */
    public static final class PhysicalMemory {

        private final long total;
        private final long free;
        private final long used;
        private final double percentage;

        public PhysicalMemory(long total, long free, long used, double percentage) {
            this.total = total;
            this.free = free;
            this.used = used;
            this.percentage = percentage;
        }

        public long getTotal() {
            return total;
        }

        public long getFree() {
            return free;
        }

        public long getUsed() {
            return used;
        }

        public double getPercentage() {
            return percentage;
        }
    }

    /**
     * JVM 内存信息
     */
    public static final class JvmMemory {

        private final long total;
        private final long free;
        private final long max;
        private final long used;
        private final double percentage;

        public JvmMemory(long total, long free, long max, long used, double percentage) {
            this.total = total;
            this.free = free;
            this.max = max;
            this.used = used;
            this.percentage = percentage;
        }

        public long getTotal() {
            return total;
        }

        public long getFree() {
            return free;
        }

        public long getMax() {
            return max;
        }

        public long getUsed() {
            return used;
        }

        public double getPercentage() {
            return percentage;
        }
    }
}
