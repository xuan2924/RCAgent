package io.rcagent.telemetry.storage;

import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;

class StorageAdmissionTest {
    @Test void writeBudgetIsBoundedAndReleased() {
        var admission=new StorageAdmission(2);
        try (var first=admission.acquireWrite(); var second=admission.acquireWrite()) {
            assertThatThrownBy(admission::acquireWrite).isInstanceOf(io.rcagent.common.BusinessException.class);
        }
        try (var restored=admission.acquireWrite()) { assertThat(restored).isNotNull(); }
    }

    @Test void defaultBudgetCoversEveryOtlpConsumerThread() {
        var admission=new StorageAdmission();
        var permits=new java.util.ArrayList<StorageAdmission.Permit>();
        try {
            for(int i=0;i<6;i++) permits.add(admission.acquireWrite());
        } finally {
            permits.forEach(StorageAdmission.Permit::close);
        }
    }
}
