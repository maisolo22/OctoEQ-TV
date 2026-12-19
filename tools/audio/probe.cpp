// Standalone host-side test of Android's DPFrequency, not an Android device measurement.
// Arguments: sample rate, frame duration in ms, input gain in dB, 10 centers and 10 cutoffs.
#include "DPFrequency.h"
#include <array>
#include <complex>
#include <cstdlib>
#include <iostream>
#include <vector>

constexpr int bands = 10;
constexpr int channels = 2;
constexpr double amplitude = 0.025;
using Spectrum = std::array<std::array<double, bands>, channels>;

int main(int argc, char** argv) {
    if (argc != 4 + 2 * bands) return 2;
    const int rate = std::atoi(argv[1]);
    const float frameMs = std::atof(argv[2]);
    const float inputDb = std::atof(argv[3]);
    if (rate < 32000 || rate > 96000 || !(frameMs >= 5 && frameMs <= 100)) return 2;
    int n = 8;
    while (n < int(frameMs * rate / 1000)) n *= 2;
    int centers[bands];
    float cuts[bands];
    for (int i = 0; i < bands; ++i) {
        centers[i] = std::atoi(argv[4 + i]);
        cuts[i] = std::atof(argv[4 + bands + i]);
    }
    std::vector<float> input(rate * channels * 2);
    std::vector<float> output(input.size());
    for (int i = 0; i < rate * 2; ++i) {
        for (int freq : centers) {
            for (int ch = 0; ch < channels; ++ch)
                input[channels*i + ch] += amplitude * sin(2*M_PI*freq*i/rate + ch*1.3);
        }
    }
    double maxOther = 0, maxEditError = 0, maxReturn = 0, flatError = 0;
    for (int edit = 0; edit < bands; ++edit) {
        dp_fx::DPFrequency dsp{};
        dsp.init(channels, true, bands, false, 0, false, 0, false);
        dsp.configure(n, n/2, rate);
        for (int ch = 0; ch < channels; ++ch) {
            auto *channel = dsp.getChannel(ch);
            channel->setInputGain(inputDb);
            auto *eq = channel->getPreEq();
            eq->setEnabled(true);
            for (int b = 0; b < bands; ++b) eq->getBand(b)->init(true, cuts[b], 0);
        }
        Spectrum baseline{};
        bool first = true;
        for (int level : {0, 3, -3, 0}) {
            for (int ch = 0; ch < channels; ++ch)
                dsp.getChannel(ch)->getPreEq()->getBand(edit)->setGain(level);
            for (size_t offset = 0; offset < input.size(); offset += 512)
                dsp.processSamples(input.data() + offset, output.data() + offset,
                                   std::min<size_t>(512, input.size() - offset));
            for (int ch = 0; ch < channels; ++ch) {
                for (int b = 0; b < bands; ++b) {
                    std::complex<double> sum{};
                    // Skip transients; measure the second second of each stage.
                    for (int i = rate; i < rate*2; ++i)
                        sum += double(output[channels*i + ch]) * std::polar(1., -2*M_PI*centers[b]*i/rate);
                    const auto db = 20*log10(abs(sum)*2/rate/amplitude);
                    if (!std::isfinite(db)) return 3;
                    if (first) {
                        baseline[ch][b] = db;
                        flatError = std::max(flatError, std::abs(db - inputDb));
                        continue;
                    }
                    const auto delta = db - baseline[ch][b];
                    if (level == 0) maxReturn = std::max(maxReturn, std::abs(delta));
                    else if (b == edit) maxEditError = std::max(maxEditError, std::abs(delta - level));
                    else maxOther = std::max(maxOther, std::abs(delta));
                }
            }
            first = false;
        }
    }
    std::cout << rate << " Hz, " << frameMs << " ms, " << n << " samples, " << inputDb
              << " dB input: max dB error [other=" << maxOther << ", edit=" << maxEditError
              << ", return=" << maxReturn << ", flat=" << flatError << "]" << std::endl;
    return (maxOther < 0.05 && maxEditError < 0.05 && maxReturn < 0.01 && flatError < 0.01) ? 0 : 1;
}
