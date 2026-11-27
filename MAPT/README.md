# Multi-Agent Pointer Transformer

Official code repository of AAAI'26 paper "Multi-Agent Pointer Transformer: Seq-to-Seq Reinforcement Learning for Multi-Vehicle Dynamic Pickup-Delivery Problems"

This paper addresses the cooperative Multi-Vehicle Dynamic Pickup and Delivery Problem with Stochastic Requests (MVDPDPSR) and proposes an end-to-end centralized decision-making framework based on sequence-to-sequence, named Multi-Agent Pointer Transformer (MAPT).

## Problem Scenario

<img src="images/scenio.svg" alt="Problem Scenario" width="60%">

The Multi-Vehicle Dynamic Pickup and Delivery Problem with Stochastic Requests (MVDPDPSR) is a dynamic variant of the traditional pickup-delivery problem, designed for logistics settings where service requests appear unpredictably over time. The problem consists of a network of stations with known travel times, a fleet of vehicles with limited capacity, and time-dependent pickup-delivery requests. Each request appears at a specific time and specifies its pickup location, delivery location, cargo volume, and associated profit.

At each discrete time step, the scheduler assigns visible and feasible requests to vehicles at the same station and selects the next destination for idle vehicles. The goal is to maximize the total profit from completed deliveries while accounting for travel cost. MVDPDPSR provides a formal framework for studying decision-making in dynamic, request-driven transportation systems.


## Decision Paradigm

<img src="images/decision.svg" alt="Decision Paradigm" width="60%">

Rolling Horizon methods convert a dynamic problem into static subproblems by collecting requests over a time window before planning. However, this waiting process delays already-arrived requests, and solving the subproblems is often computationally expensive, limiting real-time applicability. In contrast, Markov Decision Process (MDP) planning is triggered at every time step, allowing decisions to be made immediately as new requests appear.


## MAPT Architecture

![MAPT Architecture](images/architecture.svg)  

We propose the Multi-Agent Pointer Transformer (MAPT), which is built on the Transformer Encoder-Decoder architecture.
We model MVDPDPSR as a Markov Decision Process, at each time step of the MDP, the current state is fed into MAPT for decision-making.
The Encoder processes the states of all entities and incorporates a Relation-Aware Attention module to capture inter-entity relationships. The Decoder generates actions for each entity in an AutoRegressive manner. To enhance exploration during reinforcement learning, we integrate informative priors into the action selection process.

## Usage

### Prepare

```bash
pip install -r requirements.txt
```

To prepare real-world datasets, please download the **open source dataset** [DHRD](https://github.com/deliveryhero/dh-reco-dataset?tab=readme-ov-file) and put it in `data` directory.


### Train

```bash
python train_mvdpdp.py --algorithm mapt --env_config_path envs/mvdpdp/env_uniform.yaml --num_episodes 16384 --n_rollout_threads 256 --mini_batch_size 256 --lr 0.0001 --eval_episodes 128
python train_mvdpdp.py --algorithm mapt --env_config_path envs/mvdpdp/env_dhrd.yaml --num_episodes 16384 --n_rollout_threads 256 --mini_batch_size 256 --lr 0.0001 --eval_episodes 128 --dataset=tw
```

### Test

```bash
python train_mvdpdp.py --algorithm mapt --env_config_path envs/mvdpdp/env_uniform.yaml --num_episodes 16384 --n_rollout_threads 256 --mini_batch_size 256 --lr 0.0001 --eval_episodes 128 --only_eval
python train_mvdpdp.py --algorithm mapt --env_config_path envs/mvdpdp/env_dhrd.yaml --num_episodes 16384 --n_rollout_threads 256 --mini_batch_size 256 --lr 0.0001 --eval_episodes 128 --dataset=tw --only_eval
```

## Project Structure

```plainText
MAPT/
├── algorithms/        # Algorithm implementations
├── config.py          # Configuration parameters
├── data/              # Data processing utilities
├── envs/              # Environment configurations
├── runner/            # Reinforcement learning runner
├── utils/             # Reinforcement learning utilities
```

## Acknowledgements

Our code is bulit upon [MAT](https://github.com/PKU-MARL/Multi-Agent-Transformer).