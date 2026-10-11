package com.scrooge.crm.documentverification.application;

import com.scrooge.crm.documentverification.api.ApiFailure;
import com.scrooge.crm.documentverification.jobs.JobStore;
import java.util.UUID;
import org.springframework.stereotype.Service;

@Service
public class AnalysisService {
    private final JobStore jobs;
    private final Ports.Storage storage;
    private final ImagePolicy images;
    public AnalysisService(JobStore jobs, Ports.Storage storage, ImagePolicy images) {
        this.jobs = jobs; this.storage = storage; this.images = images;
    }
    public JobStore.Job submit(UUID client, UUID actor, String key, byte[] bytes, String type) {
        if (!key.matches("[A-Za-z0-9._:-]{1,128}")) throw new ApiFailure(400, "Invalid Idempotency-Key");
        var image = images.validate(bytes, type);
        var replay = jobs.replay(actor, client, key);
        if (replay.isPresent()) return compatible(replay.get(), image.sha256());
        UUID id = UUID.randomUUID();
        String objectKey = "document-analyses/" + client + "/" + id + "/original";
        storage.put(objectKey, bytes, image.contentType());
        // An insertion conflict or failed DB write leaves an orphan upload for lifecycle cleanup.
        var job = jobs.insert(id, client, actor, key, image.sha256(), objectKey, image.contentType(), image.width(), image.height());
        return compatible(job, image.sha256());
    }
    public JobStore.Job get(UUID client, UUID id) {
        var job = jobs.find(id).orElseThrow(() -> new ApiFailure(404, "Analysis not found"));
        if (!job.clientId().equals(client)) throw new ApiFailure(404, "Analysis not found");
        return job;
    }
    public byte[] mask(JobStore.Job job) {
        if (job.maskKey() == null) throw new ApiFailure(404, "Mask not available");
        return storage.get(job.maskKey());
    }
    private JobStore.Job compatible(JobStore.Job job, String hash) {
        if (!job.hash().equals(hash)) throw new ApiFailure(409, "Idempotency-Key used with different image bytes");
        return job;
    }
}
