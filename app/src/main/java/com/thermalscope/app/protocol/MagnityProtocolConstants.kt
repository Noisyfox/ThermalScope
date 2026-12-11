package com.thermalscope.app.protocol

/**
 * 巨哥电子 (Magnity) USB OTG 热成像摄像头完整协议常量
 * 逆向提取自 libcoresdk.so (v2.2.8) 与 libthermogroupsdk.so
 */
object MagnityProtocolConstants {
    // USB 设备标识
    const val VENDOR_ID: Int = 0x833C        // 33596
    const val PRODUCT_ID_CORE: Int = 0x0001  // CoreSDK / Cx / 160Core / Mx
    const val PRODUCT_ID_TG: Int = 0x0002    // ThermoGroupSDK / C1 / M3 / M6

    // CoreSDK (PID 0x0001) USB Bulk 端点地址
    const val EP_CMD_OUT: Int = 0x03         // Host -> Camera 控制指令
    const val EP_CMD_IN: Int = 0x82          // Camera -> Host 控制响应
    const val EP_STREAM_IN: Int = 0x81       // Camera -> Host 实时原始帧流
    const val EP_CALI_IN_V1: Int = 0x83      // 校准表下载端点 (fwFlags & 0xF0000000 == 0x10000000)
    const val EP_CALI_IN_V2: Int = 0x84      // 校准表下载端点 (其他硬件版本)

    // ThermoGroupSDK (PID 0x0002) USB Bulk 端点地址
    const val EP_TG_CMD_OUT: Int = 0x01
    const val EP_TG_STREAM_IN: Int = 0x82

    // USB 传输超时 (毫秒)
    const val TIMEOUT_CMD_OUT_MS: Int = 500
    const val TIMEOUT_CMD_IN_MS: Int = 2000
    const val TIMEOUT_STREAM_IN_MS: Int = 500
    const val TIMEOUT_CALI_IN_MS: Int = 60_000

    // 控制响应与下载块大小
    const val CMD_RESPONSE_MAX_BYTES: Int = 4096
    const val CALI_CHUNK_MAX_BYTES: Int = 512 * 1024 // 524288 B
    const val CALI_FILE_MAX_BYTES: Int = 100 * 1024 * 1024 // 100 MB (0x6400000)

    // CoreSDK 控制指令码 (Little-Endian uint32)
    const val CMD_GET_CAM_INFO_1: Int = 0x6BB6B66B
    const val CMD_GET_CAM_INFO_2: Int = 0x6BB6B66C
    const val CMD_SET_CAM_INFO_1: Int = 0x6BB6B66D
    const val CMD_SET_CAM_INFO_2: Int = 0x6BB6B66E
    const val CMD_QUERY_CALI_INFO: Int = 0x6BB6B66F
    const val CMD_DOWNLOAD_CALI: Int = 0x6BB6B670
    const val CMD_SHUTTER_CTRL: Int = 0x6BB6B672      // +uint32: 0=闭合快门(FFC), 1=打开快门
    const val CMD_START_STREAM: Int = 0x6BB6B673
    const val CMD_STOP_STREAM: Int = 0x6BB6B674
    const val CMD_EXT_CTRL_1: Int = 0x6BB6B676        // +uint32
    const val CMD_EXT_CTRL_2: Int = 0x6BB6B677        // +uint32

    // CoreSDK 控制响应 ID (Little-Endian uint32)
    const val RESP_CAM_INFO_1: Int = 0x5BB5B55B       // 56 字节载荷
    const val RESP_CAM_INFO_2: Int = 0x5BB5B55C       // 56 字节载荷
    const val RESP_CALI_INFO_1: Int = 0x5BB5B55D      // 16 字节载荷
    const val RESP_CALI_INFO_2: Int = 0x5BB5B55E      // 16 字节载荷

    // 相机信息结构体长度
    const val CAM_INFO_BLOCK_SIZE: Int = 56
    const val CALI_INFO_BLOCK_SIZE: Int = 16

    // 实时帧同步魔数与头尾长度
    const val FRAME_HEADER_MAGIC: Int = 0x1BB1B11B
    const val FRAME_FOOTER_MAGIC: Int = 0x1BB1B11C
    const val FRAME_HEADER_SIZE: Int = 28
    const val FRAME_FOOTER_SIZE: Int = 28
    const val FRAME_OVERHEAD_SIZE: Int = FRAME_HEADER_SIZE + FRAME_FOOTER_SIZE // 56

    // 校准文件 magcore.cali 魔数
    const val CALI_MAGIC_V3: Int = 0x5AA50003
    const val CALI_MAGIC_V4: Int = 0x5AA50004
    const val CALI_HEADER_SIZE_V3: Int = 36
    const val CALI_HEADER_SIZE_V4: Int = 324
}
