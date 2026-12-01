package io.hardscan.mobile;

import android.hardware.camera2.CameraAccessException;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraManager;
import android.hardware.camera2.CaptureRequest;
import android.os.Build;

import androidx.annotation.OptIn;
import androidx.camera.camera2.interop.Camera2CameraInfo;
import androidx.camera.camera2.interop.ExperimentalCamera2Interop;
import androidx.camera.core.CameraInfo;
import androidx.camera.core.CameraSelector;

import java.util.ArrayList;
import java.util.List;

@OptIn(markerClass = ExperimentalCamera2Interop.class)
record ScanLens(String cameraId, String physicalId, String label, int facing, float nearFocus,
                boolean manualFocus) {

    static List<ScanLens> available(CameraManager manager, List<CameraInfo> cameras) {
        List<ScanLens> lenses = new ArrayList<>();
        for (CameraInfo camera : cameras) {
            var info = Camera2CameraInfo.from(camera);
            String id = info.getCameraId();
            var parent = characteristics(manager, id);
            if (parent == null) continue;
            lenses.add(from(id, null, parent));
            if (Build.VERSION.SDK_INT >= 28) {
                for (String physicalId : parent.getPhysicalCameraIds()) {
                    var physical = characteristics(manager, physicalId);
                    if (physical != null && !physicalId.equals(id)) {
                        lenses.add(from(id, physicalId, physical));
                    }
                }
            }
        }
        return lenses;
    }

    private static CameraCharacteristics characteristics(CameraManager manager, String id) {
        try {
            return manager.getCameraCharacteristics(id);
        } catch (CameraAccessException | IllegalArgumentException e) {
            // Some devices do not expose the characteristics of every advertised module.
            return null;
        }
    }

    private static ScanLens from(String id, String physicalId, CameraCharacteristics info) {
        Integer facing = info.get(CameraCharacteristics.LENS_FACING);
        int direction = facing == null ? CameraCharacteristics.LENS_FACING_EXTERNAL : facing;
        String side = switch (direction) {
            case CameraCharacteristics.LENS_FACING_BACK -> "Задняя";
            case CameraCharacteristics.LENS_FACING_FRONT -> "Передняя";
            default -> "Внешняя камера";
        };
        Float distance = info.get(CameraCharacteristics.LENS_INFO_MINIMUM_FOCUS_DISTANCE);
        float[] focal = info.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS);
        int[] modes = info.get(CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES);
        boolean afOff = false;
        if (modes != null) {
            for (int mode : modes) {
                if (mode == CameraCharacteristics.CONTROL_AF_MODE_OFF) afOff = true;
            }
        }
        String label = side + (physicalId == null ? " · " + id : " · модуль " + physicalId);
        if (focal != null && focal.length > 0) label += " · " + focal[0] + " мм";
        float limit = distance == null ? 0f : distance;
        boolean manual = limit > 0 && afOff && info.getAvailableCaptureRequestKeys()
                .contains(CaptureRequest.LENS_FOCUS_DISTANCE);
        return new ScanLens(id, physicalId, label, direction, limit, manual);
    }

    boolean rear() {
        return facing == CameraCharacteristics.LENS_FACING_BACK;
    }

    String key() {
        return physicalId == null ? cameraId : cameraId + "/" + physicalId;
    }

    CameraSelector selector() {
        return new CameraSelector.Builder().addCameraFilter(cameras -> {
            List<CameraInfo> selected = new ArrayList<>();
            for (CameraInfo camera : cameras) {
                if (cameraId.equals(Camera2CameraInfo.from(camera).getCameraId())) selected.add(camera);
            }
            return selected;
        }).build();
    }
}
