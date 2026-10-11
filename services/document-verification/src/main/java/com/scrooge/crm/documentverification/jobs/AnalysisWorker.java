package com.scrooge.crm.documentverification.jobs;

import com.scrooge.crm.documentverification.application.ImagePolicy;
import com.scrooge.crm.documentverification.application.Ports;
import com.scrooge.crm.documentverification.inference.InferenceEvidence;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.env.Environment;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
public class AnalysisWorker {
    private static final Logger LOG = LoggerFactory.getLogger(AnalysisWorker.class);
    private final JobStore jobs;
    private final Ports.Storage storage;
    private final Ports.Ocr ocr;
    private final Ports.Inference inference;
    private final String version, checksum;
    private final boolean development;
    public AnalysisWorker(JobStore jobs, Ports.Storage storage, Ports.Ocr ocr, Ports.Inference inference, Environment env) {
        this.jobs=jobs; this.storage=storage; this.ocr=ocr; this.inference=inference;
        development=env.matchesProfiles("dev");
        version=development ? "development-stub" : env.getRequiredProperty("DOCUMENT_EXPECTED_MODEL_VERSION");
        checksum=development ? "development-stub" : env.getRequiredProperty("DOCUMENT_EXPECTED_CHECKPOINT_SHA256");
        if (!development && !checksum.matches("[0-9a-f]{64}")) throw new IllegalArgumentException("Expected converted checkpoint SHA-256");
    }
    @Scheduled(fixedDelayString="${DOCUMENT_WORKER_DELAY_MS:1000}")
    public void tick() {
        try { jobs.claim().ifPresent(this::process); }
        catch (Exception error) { LOG.warn("Analysis worker dependency unavailable"); }
    }
    private void process(JobStore.Job job) {
        var result = new LinkedHashMap<String,Object>();
        var failures = new ArrayList<String>();
        result.put("reviewRequired", true); result.put("simulated", development);
        String maskKey=null;
        try {
            byte[] image = storage.get(job.objectKey());
            if (!ImagePolicy.hash(image).equals(job.hash())) throw new IllegalArgumentException("Original bytes changed");
            try { result.put("ocr", ocr.extract(image)); }
            catch (Exception error) { failures.add("OCR_FAILED"); }
            try {
                var evidence = InferenceEvidence.validate(inference.analyze(image, job.contentType()), job.width(), job.height(), version, checksum, development);
                String key = "document-analyses/"+job.clientId()+"/"+job.id()+"/"+job.leaseId()+"/mask.png";
                storage.put(key, evidence.mask(), "image/png"); maskKey=key;
                result.put("tampering", evidence.summary());
            } catch (Exception error) { failures.add("INFERENCE_FAILED"); }
        } catch (Exception error) { failures.add("PROCESSING_FAILED"); }
        result.put("failures", failures);
        int successes=(result.containsKey("ocr") ? 1 : 0)+(result.containsKey("tampering") ? 1 : 0);
        String status=successes==2 ? "COMPLETED" : successes==1 ? "PARTIAL" : "FAILED";
        if (!jobs.finish(job, status, result, maskKey)) LOG.warn("Analysis lease expired before completion");
    }
}
