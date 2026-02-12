package com.reservation.booking.grpc;

import com.google.protobuf.*;
import io.grpc.*;
import io.grpc.stub.ClientCalls;
import lombok.extern.slf4j.Slf4j;

import java.io.IOException;
import java.io.InputStream;

/**
 * Manual gRPC stub for InventoryService.
 * This avoids needing protoc-gen-grpc-java at build time by defining
 * method descriptors and marshalling inline.
 */
@Slf4j
public class InventoryServiceStub {

    private static final String SERVICE_NAME = "inventory.InventoryService";

    private final Channel channel;

    public InventoryServiceStub(Channel channel) {
        this.channel = channel;
    }

    // ---- Reserve ----

    public InventoryGrpcClient.ReserveResult reserve(int eventId, int quantity, String requestId) {
        // Build protobuf message manually using DynamicMessage or raw bytes
        // For simplicity, we use a JSON-like approach via custom marshalling

        var method = MethodDescriptor.<ReserveRequest, ReserveResponse>newBuilder()
                .setType(MethodDescriptor.MethodType.UNARY)
                .setFullMethodName(SERVICE_NAME + "/Reserve")
                .setRequestMarshaller(new SimpleMarshaller<>(ReserveRequest.class))
                .setResponseMarshaller(new SimpleMarshaller<>(ReserveResponse.class))
                .build();

        var request = new ReserveRequest(eventId, quantity, requestId);
        var response = ClientCalls.blockingUnaryCall(channel, method, CallOptions.DEFAULT, request);

        return new InventoryGrpcClient.ReserveResult(response.success, response.remaining, response.error);
    }

    // ---- Release ----

    public InventoryGrpcClient.ReleaseResult release(int eventId, int quantity, String requestId) {
        var method = MethodDescriptor.<ReleaseRequest, ReleaseResponse>newBuilder()
                .setType(MethodDescriptor.MethodType.UNARY)
                .setFullMethodName(SERVICE_NAME + "/Release")
                .setRequestMarshaller(new SimpleMarshaller<>(ReleaseRequest.class))
                .setResponseMarshaller(new SimpleMarshaller<>(ReleaseResponse.class))
                .build();

        var request = new ReleaseRequest(eventId, quantity, requestId);
        var response = ClientCalls.blockingUnaryCall(channel, method, CallOptions.DEFAULT, request);

        return new InventoryGrpcClient.ReleaseResult(response.success, response.remaining, response.error);
    }

    // ---- GetAvailability ----

    public long getAvailability(int eventId) {
        var method = MethodDescriptor.<GetAvailabilityRequest, GetAvailabilityResponse>newBuilder()
                .setType(MethodDescriptor.MethodType.UNARY)
                .setFullMethodName(SERVICE_NAME + "/GetAvailability")
                .setRequestMarshaller(new SimpleMarshaller<>(GetAvailabilityRequest.class))
                .setResponseMarshaller(new SimpleMarshaller<>(GetAvailabilityResponse.class))
                .build();

        var request = new GetAvailabilityRequest(eventId);
        var response = ClientCalls.blockingUnaryCall(channel, method, CallOptions.DEFAULT, request);

        return response.availableTickets;
    }

    // ---- Messages as simple POJOs with protobuf-compatible serialization ----

    public record ReserveRequest(int eventId, int quantity, String requestId) implements ProtoMessage {
        @Override
        public byte[] toBytes() {
            // field 1: event_id (varint), field 2: quantity (varint), field 3: request_id
            // (string)
            var out = CodedOutputStream.newInstance(new byte[256]);
            try {
                out.writeInt32(1, eventId);
                out.writeInt32(2, quantity);
                if (requestId != null && !requestId.isEmpty())
                    out.writeString(3, requestId);
                out.flush();
            } catch (IOException e) {
                throw new RuntimeException(e);
            }
            byte[] buf = new byte[out.getTotalBytesWritten()];
            System.arraycopy(((byte[]) getField(out)), 0, buf, 0, buf.length);
            return buf;
        }
    }

    public record ReserveResponse(boolean success, long remaining, String error) {
    }

    public record ReleaseRequest(int eventId, int quantity, String requestId) {
    }

    public record ReleaseResponse(boolean success, long remaining, String error) {
    }

    public record GetAvailabilityRequest(int eventId) {
    }

    public record GetAvailabilityResponse(int eventId, long availableTickets) {
    }

    private interface ProtoMessage {
        byte[] toBytes();
    }

    // Use raw byte encoding to avoid protoc dependency
    @SuppressWarnings("unchecked")
    private static Object getField(Object obj) {
        try {
            var field = obj.getClass().getDeclaredField("buffer");
            field.setAccessible(true);
            return field.get(obj);
        } catch (Exception e) {
            return new byte[0];
        }
    }

    /**
     * A simplified MethodDescriptor.Marshaller that works with our POJO messages.
     * In production, you'd use the protoc-generated marshaller.
     */
    private static class SimpleMarshaller<T> implements MethodDescriptor.Marshaller<T> {
        private final Class<T> clazz;

        SimpleMarshaller(Class<T> clazz) {
            this.clazz = clazz;
        }

        @Override
        public InputStream stream(T value) {
            // Serialize using protobuf wire format
            try {
                if (value instanceof ReserveRequest r) {
                    byte[] buf = new byte[128];
                    var cos = CodedOutputStream.newInstance(buf);
                    cos.writeInt32(1, r.eventId());
                    cos.writeInt32(2, r.quantity());
                    if (r.requestId() != null)
                        cos.writeString(3, r.requestId());
                    cos.flush();
                    return new java.io.ByteArrayInputStream(buf, 0, cos.getTotalBytesWritten());
                } else if (value instanceof ReleaseRequest r) {
                    byte[] buf = new byte[128];
                    var cos = CodedOutputStream.newInstance(buf);
                    cos.writeInt32(1, r.eventId());
                    cos.writeInt32(2, r.quantity());
                    if (r.requestId() != null)
                        cos.writeString(3, r.requestId());
                    cos.flush();
                    return new java.io.ByteArrayInputStream(buf, 0, cos.getTotalBytesWritten());
                } else if (value instanceof GetAvailabilityRequest r) {
                    byte[] buf = new byte[32];
                    var cos = CodedOutputStream.newInstance(buf);
                    cos.writeInt32(1, r.eventId());
                    cos.flush();
                    return new java.io.ByteArrayInputStream(buf, 0, cos.getTotalBytesWritten());
                }
                return new java.io.ByteArrayInputStream(new byte[0]);
            } catch (IOException e) {
                throw new RuntimeException(e);
            }
        }

        @Override
        @SuppressWarnings("unchecked")
        public T parse(InputStream inputStream) {
            try {
                byte[] data = inputStream.readAllBytes();
                var cis = CodedInputStream.newInstance(data);

                if (clazz == ReserveResponse.class) {
                    boolean success = false;
                    long remaining = 0;
                    String error = "";
                    while (!cis.isAtEnd()) {
                        int tag = cis.readTag();
                        switch (WireFormat.getTagFieldNumber(tag)) {
                            case 1 -> success = cis.readBool();
                            case 2 -> remaining = cis.readInt64();
                            case 3 -> error = cis.readString();
                            default -> cis.skipField(tag);
                        }
                    }
                    return (T) new ReserveResponse(success, remaining, error);
                } else if (clazz == ReleaseResponse.class) {
                    boolean success = false;
                    long remaining = 0;
                    String error = "";
                    while (!cis.isAtEnd()) {
                        int tag = cis.readTag();
                        switch (WireFormat.getTagFieldNumber(tag)) {
                            case 1 -> success = cis.readBool();
                            case 2 -> remaining = cis.readInt64();
                            case 3 -> error = cis.readString();
                            default -> cis.skipField(tag);
                        }
                    }
                    return (T) new ReleaseResponse(success, remaining, error);
                } else if (clazz == GetAvailabilityResponse.class) {
                    int eventId = 0;
                    long available = 0;
                    while (!cis.isAtEnd()) {
                        int tag = cis.readTag();
                        switch (WireFormat.getTagFieldNumber(tag)) {
                            case 1 -> eventId = cis.readInt32();
                            case 2 -> available = cis.readInt64();
                            default -> cis.skipField(tag);
                        }
                    }
                    return (T) new GetAvailabilityResponse(eventId, available);
                }
                return null;
            } catch (IOException e) {
                throw new RuntimeException(e);
            }
        }
    }
}
