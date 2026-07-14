// Fake TFLite module - used when real TFLite is not available
// Detection falls back to JS-based heuristics
module.exports = {
  loadModel: function() { return true; },
  runInference: function() { return []; }
};
